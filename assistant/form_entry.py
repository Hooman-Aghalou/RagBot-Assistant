"""Populate explicitly named fields on the current synthetic replica form."""

import re
from collections.abc import Callable

from assistant import replies
from assistant.lifecycle import StoppableBridge
from assistant.lookups import FixtureLookups, plain
from assistant.models import Chat, ModelError
from assistant.navigator import Leg, Navigator
from assistant.slots import checked, extract
from assistant.task_runner import Bridge, TaskReport, TaskRunner, TaskStopped
from assistant.words import options

DIGIT_WORDS = dict(zip("صفر یک دو سه چهار پنج شش هفت هشت نه".split(), "0123456789", strict=True))
WORD_DIGITS = re.compile(r"(?<!\w)(?:" + "|".join(DIGIT_WORDS) + r")(?!\w)")
ENTER = re.compile(r"وارد|بنویس|اصلاح|عوض|تغییر|جایگزین|فیلد|بذار|بگذار|بزن|enter|set|change")
QUESTIONS = re.compile(r"چطور|چگونه|چیست|چیه|کجاست|راهنما")
ALIASES = {
    "cvv2": ("cvv", "سی وی وی", "سی وی وی دو"),
    "کد تایید": ("کد تأیید", "کد یکبار مصرف", "کد یک بار مصرف", "کد پیامک", "otp"),
    "پین فعلی": ("رمز فعلی کارت", "رمز اول فعلی", "رمز دوم فعلی", "پین قدیمی", "current pin"),
    "پین جدید": ("رمز جدید کارت", "رمز اول جدید", "رمز دوم جدید", "new pin"),
    "تکرار پین جدید": (
        "تکرار رمز اول جدید",
        "تکرار رمز دوم جدید",
        "تکرار رمز جدید کارت",
        "تکرار پین",
        "repeat pin",
    ),
    "تاریخ انقضا": ("انقضا", "expiry"),
    "رمز دوم": ("رمز پویا", "رمز کارت", "card password"),
}
ENTRY_GUIDANCE = (
    "Copy only the new values explicitly requested for these fields. "
    "Codes and PINs are strings: preserve leading zeroes, including a spoken initial صفر. "
    "Read individually spoken digits in order. Format full dates as YYYY/MM/DD in the user's "
    "calendar and card expiry as month then year. Keep full years for full calendar dates."
)


def names_field(label: str, words: str) -> bool:
    names = (label, *ALIASES.get(label, ()))
    return any(re.search(rf"(?<!\w){re.escape(plain(name))}(?!\w)", words) for name in names)


def code_value(value: str, message: str) -> str | None:
    """Keep the supplied digits as text and reject short, invented or ambiguous model copies."""
    digits = re.sub(r"[\s،,\-]", "", plain(value))
    if not re.fullmatch(r"[0-9]+", digits):
        return None
    said = WORD_DIGITS.sub(lambda word: DIGIT_WORDS[word[0]], plain(message))
    runs = re.findall(r"(?<!\w)[0-9]+(?:[\s،,\-]+[0-9]+)*(?!\w)", said)
    candidates = {re.sub(r"\D", "", run) for run in runs}
    exact = {candidate for candidate in candidates if candidate.lstrip("0") == digits.lstrip("0")}
    return exact.pop() if len(exact) == 1 else None


def formatted(field: dict, value: str, text: str) -> str | None:
    ref = field["ref"]
    if ref.endswith("expiry"):
        normalized = plain(value)
        parts = re.fullmatch(r"([0-9]{1,2})\s*[/\-]\s*([0-9]{2}|[0-9]{4})", normalized)
        if parts and 1 <= int(parts[1]) <= 12:
            month, year = parts.groups()
            short = f"{month.zfill(2)}{year[-2:]}"
            return f"{short[:2]}/{short[2:]}" if ref == "noLogin-expiry" else short
        digits = code_value(value, text)
        if digits and len(digits) == 4 and 1 <= int(digits[:2]) <= 12:
            return f"{digits[:2]}/{digits[2:]}" if ref == "noLogin-expiry" else digits
        return None
    if "تاریخ" in field["description"]:
        date = re.fullmatch(r"([0-9]{4})\s*[/\-]\s*([0-9]{1,2})\s*[/\-]\s*([0-9]{1,2})", plain(value))
        if date and 1 <= int(date[2]) <= 12 and 1 <= int(date[3]) <= 31:
            return f"{date[1]}/{date[2].zfill(2)}/{date[3].zfill(2)}"
        return None
    if field.get("mock_input") and not ref.startswith(("login-", "facility-", "field-")):
        return code_value(value, text)
    return value


def fill_current(
    seen: dict,
    text: str,
    *,
    chat: Chat,
    navigator: Navigator,
    lookups: FixtureLookups,
    bridge: Bridge,
    stopped: Callable[[], bool],
    previous: dict | None,
) -> dict | None:
    """Use only the current observation, existing fill operation and the form's own validation."""
    screen = seen["screen"]
    visible = {field["ref"] for field in seen["fields"]}
    wording = plain(text).lower()
    if QUESTIONS.search(wording):
        return None
    wanted = []
    for field in navigator.visible_fields(screen, seen.get("modal")):
        ref = field["ref"]
        label = field.get("description", "").lower()
        if ref not in visible or not label or not names_field(label, wording):
            continue
        named_first = wording.startswith(plain(label) + " ")
        if not (field.get("mock_input") or named_first or ENTER.search(wording)):
            continue
        choices = options(screen, ref, lookups) if field["type"] == "choice" else []
        wanted.append(field | {"ask": label, "options": choices})
    if not wanted:
        return None
    try:
        by_ref = {field["ref"]: field for field in wanted}
        offered = [field | {"options": [item["label"] for item in field["options"]]} for field in wanted]
        found = checked(extract(chat, [text], offered, guidance=ENTRY_GUIDANCE), wanted, [text], lookups)
        sent = {}
        runner = TaskRunner(StoppableBridge(bridge, stopped), navigator, lookups)
        for ref, value in found.items():
            field = by_ref[ref]
            item = navigator.requirement(screen, "field", field)
            if isinstance(value, dict):
                sent[item] = value
            else:
                value = formatted(field, value, text) if field["type"] == "text" else value
                if value:
                    sent[item] = runner.prepared_value(item, value)
        if not sent or set(found) != {item.ref for item in sent}:
            return {"reply": replies.FORM_VALUE_NEEDED}
        report = TaskReport(
            state=previous["state"] if previous else "arrived",
            steps=list(previous["steps"]) if previous else [],
            waiting_for=list(previous.get("waiting_for", [])) if previous else [],
        )
        runner.fill(
            Leg(screen, fields=tuple(sent)), {item.ref: value for item, value in sent.items()}, report
        )
        report.steps[-1]["form_entry"] = True
        if report.state == "review" and not seen.get("modal"):
            report.state = runner.show_review(report)
    except ModelError:
        return {"reply": replies.MODEL_FAILED}
    except TaskStopped as stop:
        return {"reply": replies.FAILED.format(reason=stop)}
    reply = replies.REVIEW_OPEN if report.state == "review" else replies.FORM_VALUES_ENTERED
    return {"report": report.as_json(), "reply": reply}

"""Populate explicitly named fields on the current synthetic replica form."""

import re
from collections.abc import Callable

from assistant import replies
from assistant.amounts import WORDS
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
    "مبلغ این ردیف": ("مبلغ",),
    "شبای مقصد": ("شماره شبا",),
    "علت انتقال": ("بابت",),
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


ROW_NUMBERS = {word: number for word, number in WORDS.items() if number <= 30}
ROW_NUMBERS.update({f"بیست و {word}": 20 + number for word, number in WORDS.items() if number < 10})
ROW_NUMBERS.update({"اول": 1, "دوم": 2, "سوم": 3, "چهارم": 4, "پنجم": 5})
ROW_VALUE = r"[0-9]{1,3}|" + "|".join(sorted(ROW_NUMBERS, key=len, reverse=True))
ROW_NUMBER = re.compile(rf"(?<!\w)(?:ردیف(?: شماره)?|مقصد شماره) ({ROW_VALUE})(?!\w)")
MORE_ROWS = re.compile(rf"(?:[،,]\s*| (?:و|یا|تا) )(?:{ROW_VALUE})(?!\w)")
ROW_REF = re.compile(r"group-row-([0-9]+)-([0-9]+)-")


def named_fields(fields: list[dict], words: str) -> list[dict]:
    """Keep the longest label at each occurrence, so 'repeat new PIN' names just its own field."""
    matches = []
    for field in fields:
        label = field.get("description", "").lower()
        for name in (label, *ALIASES.get(label, ())):
            if name:
                matches.extend(
                    (match.start(), match.end(), field["ref"])
                    for match in re.finditer(rf"(?<!\w){re.escape(plain(name))}(?!\w)", words)
                )
    named = {
        ref
        for start, end, ref in matches
        if not any(
            other <= start and end <= stop and (other, stop) != (start, end) for other, stop, _ in matches
        )
    }
    return [field for field in fields if field["ref"] in named]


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
    if ROW_REF.match(ref) and ref.endswith("-iban"):
        return plain(value).upper().removeprefix("IR").strip()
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
    pending: frozenset[str] | None = None,
    choice_options: dict | None = None,
) -> dict | None:
    """Use only the current observation, existing fill operation and the form's own validation."""
    screen = seen["screen"]
    visible = {field["ref"] for field in seen["fields"]}
    wording = plain(text).lower()
    if QUESTIONS.search(wording):
        return None
    fields = navigator.visible_fields(screen, seen.get("modal"))
    named = named_fields(fields, wording)
    row_fields = any("*" in field["ref"] for field in named)
    row_mentions = list(ROW_NUMBER.finditer(wording)) if row_fields else []
    mentioned_rows = {
        int(number) if number.isascii() and number.isdigit() else ROW_NUMBERS[number]
        for number in (mention[1] for mention in row_mentions)
    }
    if row_fields and (
        len(mentioned_rows) != 1 or any(MORE_ROWS.match(wording, mention.end()) for mention in row_mentions)
    ):
        return {"reply": replies.FORM_ROW_NEEDED}
    row = next(iter(mentioned_rows), None)
    wanted = []
    for field in named:
        ref = field["ref"]
        label = field["description"].lower()
        if pending is not None and (ref in pending or field.get("requires")):
            continue
        if "*" in ref:
            variants = [
                candidate
                for candidate in visible
                if (match := ROW_REF.match(candidate))
                and int(match[1]) + 1 == row
                and candidate == ref.replace("*", f"{match[1]}-{match[2]}")
                and not navigator.is_user_only(candidate)
            ]
            if len(variants) != 1:
                return {"reply": replies.FORM_ROW_FIELD_MISSING.format(row=row, field=label)}
            field = field | {"ref": variants[0]}
        elif ref not in visible:
            continue
        named_first = wording.startswith(plain(label) + " ")
        if not (row_fields or field.get("mock_input") or named_first or ENTER.search(wording)):
            continue
        choices = []
        if field["type"] == "choice":
            choice_ref = "account-transfer-reason" if ref == "group-row-*-reason" else ref
            choices = (choice_options or {}).get(ref) or options(screen, choice_ref, lookups)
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
        entered = {item.ref: value for item, value in sent.items()}
        if set(entered) != set(by_ref):
            labels = "، ".join(field["description"] for field in wanted)
            return {"reply": replies.FORM_VALUE_NEEDED.format(fields=labels)}
        report = TaskReport(
            state=previous["state"] if previous else "arrived",
            steps=list(previous["steps"]) if previous else [],
            waiting_for=list(previous.get("waiting_for", [])) if previous else [],
        )
        runner.fill(Leg(screen, fields=tuple(sent)), entered, report)
    except ModelError:
        return {"reply": replies.MODEL_FAILED}
    except TaskStopped as stop:
        return {"reply": replies.FAILED.format(reason=stop)}
    report.steps[-1]["form_entry"] = True
    try:
        if report.state == "review" and not seen.get("modal"):
            report.state = runner.show_review(report)
    except TaskStopped as stop:
        return {"report": report.as_json(), "reply": replies.FAILED.format(reason=stop)}
    reply = replies.REVIEW_OPEN if report.state == "review" else replies.FORM_VALUES_ENTERED
    return {"report": report.as_json(), "reply": reply}

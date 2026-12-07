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
from assistant.statement_dates import LEDGER_DATES, LEDGER_SCREEN, NUMERIC_DATE, statement_dates
from assistant.task_runner import Bridge, TaskReport, TaskRunner, TaskStopped
from assistant.words import options

DIGIT_WORDS = dict(zip("صفر یک دو سه چهار پنج شش هفت هشت نه".split(), "0123456789", strict=True))
WORD_DIGITS = re.compile(r"(?<!\w)(?:" + "|".join(DIGIT_WORDS) + r")(?!\w)")
ENTER = re.compile(r"وارد|بنویس|اصلاح|عوض|تغییر|جایگزین|فیلد|بذار|بگذار|بزن|enter|set|change")
QUESTIONS = re.compile(r"چطور|چگونه|چیست|چیه|کجاست|راهنما")
ALTERNATIVE = re.compile(r"(?<!\w)(?:یا|or)(?!\w)")
DIGIT_RUN = re.compile(r"[0-9]+(?:[\s،,\-]+[0-9]+)*")
CODE_FRAME = re.compile(
    r"(?<!\w)(?:را|رو|در|برابر|با|به|مقدار|عدد|لطفا|لطفاً|کن|بکن|بشه|باشه|است|هست|"
    r"وارد|بنویس|اصلاح|عوض|تغییر|جایگزین|فیلد|بذار|بزار|بگذار|بزن|و|enter|set|change|to)(?!\w)"
)
CORRECTION = re.compile(r"^(?:نه|خیر)(?:[،,]\s*|$)")
REPLACE_WITH = re.compile(r"(?<!\w)(?:(?:عوض|اصلاح|جایگزین) کن|تغییر بده) به ")
CVV_LABEL = r"(?:cvv|سی ?وی ?وی(?:تو)?)(?: ?2| دو)?"
ALIASES = {
    "مبلغ این ردیف": ("مبلغ",),
    "شبای مقصد": ("شماره شبا",),
    "علت انتقال": ("بابت",),
    "کد تایید": ("کد تأیید", "کد یکبار مصرف", "کد یک بار مصرف", "کد پیامک", "otp", "او تی پی", "اوتی پی"),
    "پین فعلی": (
        "رمز فعلی کارت",
        "رمز اول فعلی",
        "رمز دوم فعلی",
        "رمز 1 فعلی",
        "رمز 2 فعلی",
        "پین قدیمی",
        "current pin",
    ),
    "پین جدید": ("رمز جدید کارت", "رمز اول جدید", "رمز دوم جدید", "رمز 1 جدید", "رمز 2 جدید", "new pin"),
    "تکرار پین جدید": (
        "تکرار رمز اول جدید",
        "تکرار رمز دوم جدید",
        "تکرار رمز 1 جدید",
        "تکرار رمز 2 جدید",
        "تکرار رمز جدید کارت",
        "تکرار پین",
        "repeat pin",
    ),
    "تاریخ انقضا": ("انقضا", "expiry"),
    "رمز دوم": ("رمز 2", "رمز پویا", "رمز کارت", "card password"),
    "شماره موبایل": ("شماره تلفن همراه",),
    "شماره تلفن همراه": ("شماره موبایل",),
    "شماره تلفن همراه جدید": ("شماره موبایل جدید",),
}
ENTRY_GUIDANCE = (
    "Copy only the new values explicitly requested for these fields. Use null for ambiguous values. "
    "Label numbers and ordinals are part of the field name. Preserve leading zeroes in text values. "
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


def field_mentions(fields: list[dict], words: str) -> list[tuple[int, int, str]]:
    """Position of each whole label, keeping longer names such as 'repeat new PIN' intact."""
    matches = set()
    for field in fields:
        label = (field.get("description") or "").lower()
        if not label:
            continue
        names = [re.escape(plain(name)).replace("،", "،?") for name in (label, *ALIASES.get(label, ()))]
        if label == "cvv2":
            names = [CVV_LABEL]
        for name in names:
            matches.update(
                (match.start(), match.end(), field["ref"])
                for match in re.finditer(rf"(?<!\w){name}(?!\w)", words)
            )
    return sorted(
        (start, end, ref)
        for start, end, ref in matches
        if not any(
            other <= start and end <= stop and (other, stop) != (start, end) for other, stop, _ in matches
        )
    )


def named_fields(fields: list[dict], words: str) -> list[dict]:
    named = {ref for _, _, ref in field_mentions(fields, words)}
    return [field for field in fields if field["ref"] in named]


def code_value(parts: tuple[str, ...]) -> str | None:
    """Read one digit sequence from a label's value, keeping any leading zeroes."""
    value = None
    for part in parts:
        for index, clause in enumerate(REPLACE_WITH.split(part, maxsplit=1)):
            said = WORD_DIGITS.sub(lambda word: DIGIT_WORDS[word[0]], clause)
            digits = CODE_FRAME.sub("|", said).strip(" |،,:.!=\t")
            if not digits and index == 0:
                continue
            if (value is not None and index == 0) or not DIGIT_RUN.fullmatch(digits):
                return None
            groups = re.findall(r"[0-9]+", digits)
            if sum(len(group) > 1 for group in groups) > 1:
                return None
            value = "".join(groups)
    return value


def numeric_code(field: dict) -> bool:
    ref = field["ref"]
    return (
        field.get("mock_input", False)
        and not ref.endswith("expiry")
        and not ref.startswith(("login-", "facility-", "field-"))
    )


def formatted(field: dict, value: str, parts: tuple[str, ...]) -> str | None:
    ref = field["ref"]
    if ROW_REF.match(ref) and ref.endswith("-iban"):
        return plain(value).upper().removeprefix("IR").strip()
    if "تاریخ" in field["description"] and any(ALTERNATIVE.search(part) for part in parts):
        return None
    if ref.endswith("expiry"):
        normalized = plain(value)
        expiry = re.fullmatch(r"([0-9]{1,2})\s*[/\-]\s*([0-9]{2}|[0-9]{4})", normalized)
        if expiry and 1 <= int(expiry[1]) <= 12:
            month, year = expiry.groups()
            short = f"{month.zfill(2)}{year[-2:]}"
            return f"{short[:2]}/{short[2:]}" if ref == "noLogin-expiry" else short
        digits = code_value(parts)
        if (
            digits
            and normalized.lstrip("0") == digits.lstrip("0")
            and len(digits) == 4
            and 1 <= int(digits[:2]) <= 12
        ):
            return f"{digits[:2]}/{digits[2:]}" if ref == "noLogin-expiry" else digits
        return None
    if "تاریخ" in field["description"]:
        date = re.fullmatch(NUMERIC_DATE, plain(value))
        if date and 1 <= int(date[2]) <= 12 and 1 <= int(date[3]) <= 31:
            return f"{date[1]}/{date[2].zfill(2)}/{date[3].zfill(2)}"
        return None
    if field.get("mock_input") and (digits := plain(value)).isdigit():
        supplied = code_value(parts)
        return supplied if supplied and supplied.lstrip("0") == digits.lstrip("0") else None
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
    runner = TaskRunner(StoppableBridge(bridge, stopped), navigator, lookups)
    if screen == LEDGER_SCREEN:
        if not set(LEDGER_DATES) <= visible:
            return None
        current = {
            field["ref"]: plain(field["value"]) for field in seen["fields"] if field["ref"] in LEDGER_DATES
        }
        dates = statement_dates(wording, current)
        if isinstance(dates, str):
            return {"reply": dates}
        if dates is None:
            return None
        entries = {
            navigator.requirement(screen, "field", field): dates[field["ref"]]
            for field in fields
            if field["ref"] in dates
        }
        return enter_fields(runner, seen, entries, previous)
    mentions = field_mentions(fields, wording)
    spans: dict[tuple[int, int], set[str]] = {}
    for start, end, ref in mentions:
        spans.setdefault((start, end), set()).add(ref)
    named_refs = {ref for _, _, ref in mentions}
    named = [field for field in fields if field["ref"] in named_refs]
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
    parts_by_ref = {}
    ambiguous = False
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
        own = [span for span, refs in spans.items() if ref in refs]
        named_first = any(start == 0 for start, _ in own)
        if not (row_fields or field.get("mock_input") or named_first or ENTER.search(wording)):
            continue
        choices = []
        if field["type"] == "choice":
            choice_ref = "account-transfer-reason" if ref == "group-row-*-reason" else ref
            choices = (choice_options or {}).get(ref) or options(screen, choice_ref, lookups)
        control = field["ref"]
        wanted.append(field | {"ask": label, "options": choices})
        if len(own) != 1 or any(len(spans[span] & visible) > 1 for span in own):
            ambiguous = True
            continue
        start, end = own[0]
        next_start = next((other for other, _ in spans if other >= end), len(wording))
        parts_by_ref[control] = (wording[end:next_start],)
        if len(spans) == 1:
            parts_by_ref[control] = (CORRECTION.sub("", wording[:start].strip()), *parts_by_ref[control])
    if not wanted:
        return None
    by_ref = {field["ref"]: field for field in wanted}
    labels = "، ".join(dict.fromkeys(field["description"] for field in wanted))
    needs_value = {"reply": replies.FORM_VALUE_NEEDED.format(fields=labels)}
    if ambiguous:
        return needs_value
    try:
        codes = {ref: code_value(parts_by_ref[ref]) for ref, field in by_ref.items() if numeric_code(field)}
        if any(value is None for value in codes.values()):
            return needs_value
        other = [field for field in wanted if field["ref"] not in codes]
        found = dict(codes)
        if other:
            offered = [field | {"options": [item["label"] for item in field["options"]]} for field in other]
            found |= checked(extract(chat, [text], offered, guidance=ENTRY_GUIDANCE), other, [text], lookups)
        sent = {}
        for ref, value in found.items():
            field = by_ref[ref]
            item = navigator.requirement(screen, "field", field)
            if isinstance(value, dict):
                sent[item] = value
            else:
                if field["type"] == "text" and ref not in codes:
                    value = formatted(field, value, parts_by_ref[ref])
                if value:
                    sent[item] = runner.prepared_value(item, value)
        if {item.ref for item in sent} != by_ref.keys():
            return needs_value
    except ModelError:
        return {"reply": replies.MODEL_FAILED}
    except TaskStopped as stop:
        return {"reply": replies.FAILED.format(reason=stop)}
    return enter_fields(runner, seen, sent, previous)


def enter_fields(runner: TaskRunner, seen: dict, sent: dict, previous: dict | None) -> dict:
    screen = seen["screen"]
    report = TaskReport(
        state=previous["state"] if previous else "arrived",
        steps=list(previous["steps"]) if previous else [],
        waiting_for=list(previous.get("waiting_for", [])) if previous else [],
    )
    try:
        runner.fill(
            Leg(screen, fields=tuple(sent)), {item.ref: value for item, value in sent.items()}, report
        )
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

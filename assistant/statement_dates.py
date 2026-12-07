"""Read explicitly supplied dates for the replica's statement filter."""

import re

from assistant.amounts import WORDS
from assistant.lookups import plain

LEDGER_SCREEN = "S-016"
START, END = "ledger-start", "ledger-end"
LEDGER_DATES = (START, END)
MONTHS = "فروردین اردیبهشت خرداد تیر مرداد شهریور مهر آبان آذر دی بهمن اسفند".split()
MONTH = "|".join(MONTHS)
DAYS = {word: value for word, value in WORDS.items() if value <= 30} | {"اول": 1}
DAYS |= {f"بیست و {word}": 20 + value for word, value in DAYS.items() if value < 10}
DAYS["سی و یک"] = 31
DAY = "|".join(sorted(DAYS, key=len, reverse=True))
NUMERIC_DATE = r"([0-9]{4})\s*[/\-]\s*([0-9]{1,2})\s*[/\-]\s*([0-9]{1,2})"
DATE = re.compile(
    rf"(?<![\w/])(?:{NUMERIC_DATE}|"
    rf"([0-9]{{1,2}}|{DAY})(?:م)? (?:ماه )?({MONTH}) (?:سال )?([0-9]{{4}}))(?![\w/])"
)
DATE_HINT = rf"[0-9]|(?:امروز|دیروز|فردا|ماه|{MONTH}|{DAY})(?!\w)"
MARKER = re.compile(
    rf"(?<!\w)(?:(?P<start>از تاریخ|تاریخ شروع|از(?= (?:{DATE_HINT})|$))"
    rf"|(?P<end>تا تاریخ|تاریخ پایان|تا(?= (?:{DATE_HINT})|$)))(?!\w)"
)
FILTER_WORDS = (
    set(
        "از تا تاریخ تاریخی سال ماه روز شروع پایان بازه زمانی فیلتر صورتحساب صورت حساب حسابم بانکی گردش "
        "رو را و یا به برای بین این اون جدید لطفا لطفاً نه خیر میخوام میخوامش می خوام می خواهم "
        "اصلاح عوض تغییر جایگزین تنظیم وارد کن کنید بده بدید بزن بزنید بذار بگذار بشه باشه "
        "نشون نشان نمایش ببینم بیار بدهید امروز دیروز فردا".split()
    )
    | set(MONTHS)
    | set(WORDS)
    | {"اول"}
)
ALTERNATIVE = re.compile(r"(?<!\w)یا(?!\w)")
CORRECTION = re.compile(r"^(?:نه|خیر)(?:[ ،,]|$)|اصلاح|عوض|تغییر|جایگزین")
NEED_RANGE = "برای صورتحساب، تاریخ شروع و پایان را کامل بگویید، مثلاً از ۱ آبان ۱۴۰۵ تا ۱ آذر ۱۴۰۵."
INVALID_DATE = "تاریخ {} در تقویم شمسی معتبر نیست. لطفاً بازهٔ درست صورتحساب را بگویید."
REVERSED_RANGE = "تاریخ شروع صورتحساب باید قبل از تاریخ پایان یا برابر با آن باشد. لطفاً بازه را اصلاح کنید."


def jalali_date(match: re.Match[str]) -> str | None:
    if match[1]:
        year, month, day = map(int, match.group(1, 2, 3))
    else:
        year, month, day = (
            int(match[6]),
            MONTHS.index(match[5]) + 1,
            int(match[4]) if match[4].isdigit() else DAYS[match[4]],
        )
    if not (year and 1 <= month <= 12):
        return None
    # Match the Persian calendar's day limits in the replica's Android ICU.
    last_day = 29 + ((25 * year + 11) % 33 < 8) if month == 12 else 30 + (month <= 6)
    return f"{year:04d}/{month:02d}/{day:02d}" if 1 <= day <= last_day else None


def statement_dates(text: str, current: dict[str, str] | None = None) -> dict[str, str] | str | None:
    """Return a date update, a clarification, or None when no dates were requested."""
    words = plain(text).strip(" .!؟?،,")
    if current is not None:
        # The open screen alone does not establish intent. Other task words go to the router.
        tokens = re.findall(r"[^\W_]+", words)
        for word in tokens:
            base = word.removesuffix("م")
            if word not in FILTER_WORDS and base not in FILTER_WORDS and not base.isdecimal():
                return None
    markers = list(MARKER.finditer(words))
    dates = list(DATE.finditer(words))
    if not markers:
        return NEED_RANGE if dates or re.search(rf"(?<!\w)(?:{MONTH})(?!\w)", words) else None
    if len(dates) != len(markers) or ALTERNATIVE.search(words):
        return NEED_RANGE
    values = {}
    for idx, (marker, date) in enumerate(zip(markers, dates, strict=True)):
        ref = START if marker.lastgroup == "start" else END
        end = markers[idx + 1].start() if idx + 1 < len(markers) else len(words)
        if ref in values or not marker.end() <= date.start() < end:
            return NEED_RANGE
        value = jalali_date(date)
        if not value:
            return INVALID_DATE.format("شروع" if ref == START else "پایان")
        values[ref] = value
    if len(values) == 1 and (
        current is None or markers[0][0] in ("از", "تا") and not CORRECTION.search(words)
    ):
        return NEED_RANGE
    dates_by_ref = (current or {}) | values
    if not all(dates_by_ref.get(ref) for ref in LEDGER_DATES):
        return NEED_RANGE
    if dates_by_ref[START] > dates_by_ref[END]:
        return REVERSED_RANGE
    return values

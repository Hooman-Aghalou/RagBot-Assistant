"""Existing graph turns can fill and correct the current replica form without authorizing it."""

import pytest
from agent_fakes import PROFILE, FakeChat, FakeEmbeddings, RecordingApp
from langgraph.types import Command
from test_react_loop import StepChat, call

from assistant import replies
from assistant.agent_nodes import Tools
from assistant.agent_state import new_request
from assistant.intent import FeatureIndex
from assistant.lifecycle import next_input
from assistant.lookups import FixtureLookups
from assistant.navigator import Navigator
from assistant.react_graph import build_agent
from assistant.statement_dates import INVALID_DATE, NEED_RANGE, REVERSED_RANGE


class CurrentForm:
    def __init__(self, screen: str, refs: list[str], modal: str | None = None) -> None:
        self.observation = {
            "screen": screen,
            "fields": [{"ref": ref, "value": ""} for ref in refs],
            "modal": modal,
        }
        self.calls: list[tuple[str, dict]] = []

    def send(self, operation: str, arguments: dict) -> dict:
        assert operation in {"navigate", "fill_form", "show_review"}
        if operation == "navigate":
            assert arguments["destination"] == self.observation["screen"]
        self.calls.append((operation, arguments))
        if operation == "fill_form":
            for field in self.observation["fields"]:
                ref = field["ref"]
                if ref in arguments["values"] and not ref.startswith(("card-transfer-", "secret-")):
                    value = arguments["values"][ref]
                    field["value"] = str(value["value"]) if isinstance(value, dict) else value
        return {"outcome": "succeeded", "observation": self.observation}


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_dictated_cvv_expiry_and_correction_stay_on_the_card_transfer_review(agent: str) -> None:
    form = CurrentForm("S-176", ["card-transfer-cvv2", "card-transfer-expiry"])
    chat = FakeChat([{"card-transfer-expiry": "8/1407"}])
    navigator = Navigator(PROFILE)
    graph = build_agent(
        Tools(
            chat,
            FeatureIndex(PROFILE["features"], FakeEmbeddings()),
            navigator,
            FixtureLookups(),
            form,
            lambda: form.observation["screen"],
            observed=lambda: form.observation,
        ),
        agent,
    )
    config = {"configurable": {"thread_id": "voice-entry"}}
    start = new_request("voice-entry", "") | {
        "task_state": "ready_for_user",
        "report": {"state": "review", "steps": [{"screen": "S-176"}]},
    }
    words = "سی وی ویتو بزن صفر یک دو سه و تاریخ انقضا ماه هشت سال هزار و چهارصد و هفت"
    result = graph.invoke(start | next_input(start, "voice-entry", words), config)
    assert result["turns"][-1]["text"] == words
    assert result["reply"] == replies.REVIEW_OPEN
    correction = "نه، سیوی وی دو رو بزن صفر یک نه چهار"
    result = graph.invoke(next_input(result, "voice-entry", correction), config)
    assert result["report"]["state"] == "review"
    assert result["turns"][-1]["text"] == correction
    assert form.calls == [
        (
            "fill_form",
            {"form": "S-176", "values": {"card-transfer-cvv2": "0123", "card-transfer-expiry": "0807"}},
        ),
        ("show_review", {}),
        ("fill_form", {"form": "S-176", "values": {"card-transfer-cvv2": "0194"}}),
        ("show_review", {}),
    ]
    assert result["report"]["steps"][-2]["arguments"]["values"] == {"card-transfer-cvv2": "0194"}
    result = graph.invoke(next_input(result, "voice-entry", "تایید کن"), config)
    assert result["reply"] == replies.CONFIRM_BY_TOUCH
    assert len(form.calls) == 4


@pytest.mark.parametrize(
    ("screen", "ref", "words", "read", "expected", "modal"),
    [
        ("S-135", "secret-new", "رمز ۲ جدید رو بزن صفر یک دو سه", None, "0123", None),
        ("S-141", "secret-current", "پین قدیمی ۰۱۲۳", None, "0123", None),
        ("S-135", "otp-code", "او تی پی صفر پنج چهار سه دو", None, "05432", "otp-code"),
        ("S-082", "support-otp", "کد یک‌بار مصرف ۰۵۴۳۲", None, "05432", "support-otp"),
        ("S-203", "payment-card-cvv2", "CVV ۲ را ۰۲۳۴ بزن", None, "0234", None),
        ("S-119", "secure-cvv2", "سی وی وی ۰۲۳۴", None, "0234", None),
        ("S-176", "card-transfer-cvv2", "CVV2 0123 رو عوض کن به 0194", None, "0194", None),
        ("S-118", "secret-cvv2", "۰۲۳۴ را در CVV2", None, "0234", None),
        ("S-118", "noLogin-expiry", "انقضا صفر هشت صفر هفت", "807", "08/07", None),
        ("S-211", "topup-phone", "شماره تلفن همراه را ۰۹۱۲۰۰۰۰۰۰۰ بزن", "۰۹۱۲۰۰۰۰۰۰۰", "09120000000", None),
        ("S-027", "login-password", "رمز ورود SampleMock وارد کن", "SampleMock", "SampleMock", None),
        ("S-065", "field-new", "رمز جدید رو بزن صفر یک دو سه", "123", "0123", None),
        ("S-027", "login-username", "نام کاربری SampleMock وارد کن", "SampleMock", "SampleMock", None),
        ("S-181", "schedule-start", "تاریخ شروع ۱۴۰۵/۹/۱ وارد کن", "۱۴۰۵/۹/۱", "1405/09/01", None),
    ],
)
def test_current_form_text_categories(screen, ref, words, read, expected, modal) -> None:
    app = CurrentForm(screen, [ref], modal)
    graph = build_agent(
        Tools(
            FakeChat([{ref: read}] if read is not None else []),
            FeatureIndex(PROFILE["features"], FakeEmbeddings()),
            Navigator(PROFILE),
            FixtureLookups(),
            app,
            lambda: screen,
            observed=lambda: app.observation,
        ),
        "workflow",
    )
    result = graph.invoke(new_request("voice-entry", words), {"configurable": {"thread_id": "voice-entry"}})
    assert result["report"]["state"] == "arrived"
    assert app.calls == [("fill_form", {"form": screen, "values": {ref: expected}})]


def graph_for(agent, form, answers, lookups=None):
    chat = StepChat(answers) if agent == "react" else FakeChat(answers)
    return build_agent(
        Tools(
            chat,
            FeatureIndex(PROFILE["features"], FakeEmbeddings()),
            Navigator(PROFILE),
            lookups or FixtureLookups(),
            form,
            lambda: form.observation["screen"],
            observed=lambda: form.observation,
        ),
        agent,
    )


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_named_date_correction_updates_the_open_task_and_given_values(agent):
    ref = "schedule-start"
    form = CurrentForm("S-181", [ref])
    graph = graph_for(agent, form, [{ref: "۱۴۰۵/۹/۲"}])
    config = {"configurable": {"thread_id": "date-correction"}}
    start = new_request("date-correction", "شروع از ۱۴۰۵/۹/۱") | {
        "task_state": "ready_for_user",
        "plan": {
            "requirements": [{"ref": ref, "kind": "field", "screen": "S-181"}],
        },
        "values": {ref: "1405/09/01"},
        "given": {ref: "1405/09/01"},
        "report": {"state": "review", "steps": [{"screen": "S-181"}]},
    }
    text = "تاریخ شروع ۱۴۰۵/۹/۲ را وارد کن"
    result = graph.invoke(start | next_input(start, "date-correction", text), config)
    assert result["values"] == result["given"] == {ref: "1405/09/02"}
    assert result["messages"][-1] == text
    assert form.calls == [
        ("fill_form", {"form": "S-181", "values": {ref: "1405/09/02"}}),
        ("show_review", {}),
    ]


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_named_fields_with_one_null_require_both_values_before_filling(agent):
    form = CurrentForm("S-176", ["card-transfer-cvv2", "card-transfer-expiry"])
    graph = graph_for(agent, form, [{"card-transfer-cvv2": "012", "card-transfer-expiry": None}])
    config = {"configurable": {"thread_id": "incomplete-values"}}
    words = "سی وی وی صفر یک دو و تاریخ انقضا را وارد کن"
    result = graph.invoke(new_request("incomplete-values", words), config)
    assert "CVV2" in result["reply"]
    assert "تاریخ انقضا" in result["reply"]
    assert result["report"] is None
    assert form.calls == []


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_pending_question_survives_two_optional_edits_without_replaying_them(agent):
    form = CurrentForm("S-187", ["group-withdraw-id"])
    navigator = Navigator(PROFILE)
    feature = next(item for item in PROFILE["features"] if item["intent"] == "group_transfer")
    planned = navigator.plan_feature("S-187", feature).as_json()
    graph = graph_for(agent, form, [{"group-withdraw-id": "0123"}, {"group-withdraw-id": "0124"}])
    config = {"configurable": {"thread_id": "pending-field"}}
    seed = new_request("pending-field", "انتقال گروهی") | {
        "plan": planned,
        "task_state": "preparing",
        "missing": ["group-source"],
        "question": "حساب مبدا مشخص نشده است.",
        "options": [{"ref": "group-source=account-1", "label": "حساب نمونه"}],
        "report": {"state": "waiting", "steps": [], "waiting_for": ["group-source"]},
    }
    if agent == "react":
        seed["steps"] = [call("ask_user", question="؟")]
    graph.update_state(config, seed, as_node="advance" if agent == "workflow" else "think")
    first = graph.invoke(None, config)["__interrupt__"][0].value
    for value in ("0123", "0124"):
        result = graph.invoke(Command(resume=f"شناسه برداشت {value} وارد کن"), config)
        pending = result["__interrupt__"][0].value
        assert pending["question"] == f"{replies.FORM_VALUES_ENTERED}\n{first['question']}"
        assert pending["options"] == first["options"]
        assert pending["fields"] == first["fields"] == ["group-source"]
        assert result["missing"] == ["group-source"]
    assert form.calls == [
        ("fill_form", {"form": "S-187", "values": {"group-withdraw-id": value}}) for value in ("0123", "0124")
    ]
    assert len(result["report"]["steps"]) == 2
    assert graph.invoke(Command(resume="cancel"), config)["task_state"] == "cancelled"
    assert len(form.calls) == 2


class SampleAccountLookups(FixtureLookups):
    def records(self, lookup: str) -> list[dict]:
        rows = super().records(lookup)
        if lookup == "accounts":
            return [row | {"type": "حساب نمونه"} if row["key"] == "account-1" else row for row in rows]
        return rows


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_combined_pending_answer_fills_optional_once_and_advances_through_lookup(agent):
    form = CurrentForm("S-187", ["group-source", "group-total", "group-withdraw-id"])
    navigator = Navigator(PROFILE)
    feature = next(item for item in PROFILE["features"] if item["intent"] == "group_transfer")
    planned = navigator.plan_feature("S-187", feature).as_json() | {
        "intent": "group_transfer",
        "start": "S-187",
        "preset": [],
        "when": [None, []],
    }
    answers = [{"group-withdraw-id": "0123"}]
    if agent == "react":
        answers.append(call("open_review"))
    graph = graph_for(agent, form, answers, SampleAccountLookups())
    config = {"configurable": {"thread_id": "combined-answer"}}
    seed = new_request("combined-answer", "انتقال گروهی ۵۰ هزار ریال") | {
        "plan": planned,
        "task_state": "preparing",
        "values": {"group-total": {"value": 50000, "unit": "IRR"}},
        "missing": ["group-source"],
        "report": {"state": "waiting", "steps": [], "waiting_for": ["group-source"]},
    }
    if agent == "react":
        seed["steps"] = [call("ask_user", question="؟")]
    graph.update_state(config, seed, as_node="advance" if agent == "workflow" else "think")
    pending = graph.invoke(None, config)["__interrupt__"][0].value
    assert pending["fields"] == ["group-source"]
    assert any("حساب نمونه" in item["label"] for item in pending["options"])

    words = "حساب مبدا را حساب نمونه انتخاب کن و شناسه برداشت 0123 وارد کن"
    result = graph.invoke(Command(resume=words), config)

    assert "__interrupt__" not in result
    assert result["task_state"] == "ready_for_user"
    assert result["values"]["group-source"] == "account-1"
    assert result["missing"] == []
    assert result["messages"].count(words) == 1
    assert sum(line["text"] == words for line in result["turns"]) == 1
    assert form.calls == [
        ("fill_form", {"form": "S-187", "values": {"group-withdraw-id": "0123"}}),
        ("navigate", {"destination": "S-187"}),
        (
            "fill_form",
            {
                "form": "S-187",
                "values": {"group-source": "account-1", "group-total": {"value": 50000, "unit": "IRR"}},
            },
        ),
        ("show_review", {}),
    ]
    assert [step["arguments"]["values"] for step in result["report"]["steps"] if step.get("form_entry")] == [
        {"group-withdraw-id": "0123"}
    ]


def test_indexed_group_form_demands_one_existing_row_and_keeps_its_exact_control():
    form = CurrentForm("S-184", ["group-row-0-1-amount", "group-row-1-4-amount", "group-row-1-4-reason"])
    graph = graph_for(
        "workflow",
        form,
        [{"group-row-1-4-amount": {"value": 50000, "unit": "IRR"}, "group-row-1-4-reason": "پرداخت اجاره"}],
    )
    config = {"configurable": {"thread_id": "row-field"}}
    for words in (
        "مبلغ را ۵۰ هزار ریال وارد کن",
        "مبلغ ردیف اول و ردیف دوم را ۵۰ هزار ریال وارد کن",
        "مبلغ ردیف ۱ و ۲ را ۵۰ هزار ریال وارد کن",
        "مبلغ ردیف ۱ تا ۲ را ۵۰ هزار ریال وارد کن",
    ):
        result = graph.invoke(new_request("row-field", words), config)
        assert result["reply"] == replies.FORM_ROW_NEEDED
    result = graph.invoke(new_request("row-field", "مبلغ ردیف پنجم را ۵۰ هزار ریال وارد کن"), config)
    assert "ردیف 5" in result["reply"]
    assert form.calls == []
    words = "مبلغ ردیف دوم را ۵۰ هزار ریال و علت انتقال را پرداخت اجاره وارد کن"
    result = graph.invoke(new_request("row-field", words), config)
    assert result["reply"] == replies.FORM_VALUES_ENTERED
    assert form.calls == [
        (
            "fill_form",
            {
                "form": "S-184",
                "values": {
                    "group-row-1-4-amount": {"value": 50000, "unit": "IRR"},
                    "group-row-1-4-reason": "0",
                },
            },
        )
    ]


def test_repeat_pin_label_does_not_also_target_the_new_pin():
    form = CurrentForm("S-135", ["secret-new", "secret-retype"])
    graph = graph_for("workflow", form, [])
    config = {"configurable": {"thread_id": "repeat-pin"}}
    result = graph.invoke(new_request("repeat-pin", "تکرار پین جدید صفر یک دو سه"), config)
    assert result["reply"] == replies.FORM_VALUES_ENTERED
    assert form.calls == [("fill_form", {"form": "S-135", "values": {"secret-retype": "0123"}})]


@pytest.mark.parametrize(
    "words",
    [
        "سیوی وی دو رو بزن",
        "CVV ۲",
        "سی وی ویتو ۰۱۲۳ یا ۰۱۹۴ بزن",
        "CVV2 0123، 0194",
        "CVV2 0123 وارد نکن",
        "CVV2 رو بزن و رمز ۲ رو بزن ۰۱۹۴",
    ],
)
def test_incomplete_or_ambiguous_code_never_sends_a_partial_fill(words):
    form = CurrentForm("S-176", ["card-transfer-cvv2", "card-transfer-password"])
    graph = graph_for("workflow", form, [])
    result = graph.invoke(new_request("voice-entry", words), {"configurable": {"thread_id": "voice-entry"}})
    assert "CVV2" in result["reply"]
    assert form.calls == []


def test_combined_codes_use_the_digits_after_their_own_labels():
    form = CurrentForm("S-176", ["card-transfer-cvv2", "card-transfer-password"])
    graph = graph_for("workflow", form, [])
    words = "سیوی وی دو رو بزن صفر دو چهار و رمز ۲ رو وارد کن صفر یک دو سه چهار"
    graph.invoke(new_request("voice-entry", words), {"configurable": {"thread_id": "voice-entry"}})
    assert form.calls == [
        (
            "fill_form",
            {"form": "S-176", "values": {"card-transfer-cvv2": "024", "card-transfer-password": "01234"}},
        )
    ]


def test_same_spoken_label_on_two_visible_controls_requires_clarification():
    form = CurrentForm("S-082", ["otp-code", "support-otp"], "support-otp")
    graph = graph_for("workflow", form, [])
    words = "او تی پی صفر پنج چهار سه دو"
    result = graph.invoke(new_request("voice-entry", words), {"configurable": {"thread_id": "voice-entry"}})
    assert "کد تایید" in result["reply"]
    assert form.calls == []


def test_alternative_dates_need_a_single_value():
    form = CurrentForm("S-181", ["schedule-start"])
    graph = graph_for("workflow", form, [{"schedule-start": "1405/09/02"}])
    words = "تاریخ شروع را ۱۴۰۵/۹/۱ یا ۱۴۰۵/۹/۲ وارد کن"
    result = graph.invoke(new_request("voice-entry", words), {"configurable": {"thread_id": "voice-entry"}})
    assert "تاریخ شروع" in result["reply"]
    assert form.calls == []


STATEMENT_RANGE = "از ۱ آبان 1405 تا ۱ آذر 1405"
STATEMENT_ASR_RANGE = "از یک آبان ۱۴۰۵ تا یک آذر ۱۴۰۵"
STATEMENT_DATES = {"ledger-start": "1405/08/01", "ledger-end": "1405/09/01"}


@pytest.mark.parametrize("agent", ["workflow", "react"])
@pytest.mark.parametrize(
    "range_words",
    [STATEMENT_RANGE, STATEMENT_ASR_RANGE, f"صورتحساب حسابم رو {STATEMENT_RANGE} نشون بده"],
)
def test_statement_range_and_correction_on_open_form(agent, range_words):
    form = CurrentForm("S-016", list(STATEMENT_DATES))
    graph = graph_for(agent, form, [])
    thread = "statement-range"
    config = {"configurable": {"thread_id": thread}}
    result = graph.invoke(new_request(thread, range_words), config)
    assert result["reply"] == replies.FORM_VALUES_ENTERED
    assert form.calls == [("fill_form", {"form": "S-016", "values": STATEMENT_DATES})]

    correction = "نه، تا تاریخ ۱۴٠۵/۹/۲ اصلاح کن"
    result = graph.invoke(next_input(result, thread, correction), config)
    assert result["reply"] == replies.FORM_VALUES_ENTERED
    assert form.observation["fields"] == [
        {"ref": "ledger-start", "value": "1405/08/01"},
        {"ref": "ledger-end", "value": "1405/09/02"},
    ]
    assert form.calls[-1] == ("fill_form", {"form": "S-016", "values": {"ledger-end": "1405/09/02"}})

    for words, reply in [
        ("از تاریخ ۳۱ آبان ۱۴۰۵", INVALID_DATE.format("شروع")),
        ("از تاریخ ۳۰ اسفند ۱۴۰۵", INVALID_DATE.format("شروع")),
        ("از ۱ آذر ۱۴۰۵ تا ۱ آبان ۱۴۰۵", REVERSED_RANGE),
        ("از ١ آبان ۱۴۰۵ تا ١ آذر", NEED_RANGE),
        ("از ۱ آبان ۱۴۰۵ تا ۱ آذر ۱۴۰۵ یا ۲ آذر ۱۴۰۵", NEED_RANGE),
        ("نه، تا ۲ مهر ۱۴۰۵", REVERSED_RANGE),
        ("تایید کن", replies.CONFIRM_BY_TOUCH),
    ]:
        result = graph.invoke(next_input(result, thread, words), config)
        assert result["reply"] == reply
        assert len(form.calls) == 2


@pytest.mark.parametrize("agent", ["workflow", "react"])
@pytest.mark.parametrize(
    ("words", "dates", "reply"),
    [
        (f"صورتحساب {STATEMENT_RANGE} رو نشون بده", STATEMENT_DATES, None),
        (f"صورتحساب {STATEMENT_ASR_RANGE} رو نشون بده", STATEMENT_DATES, None),
        ("صورتحساب از ۳۱ آذر ۱۴۰۵ تا ۱ دی ۱۴۰۵", None, INVALID_DATE.format("شروع")),
        ("صورتحساب از ۱ آذر ۱۴۰۵ تا ۱ آبان ۱۴۰۵", None, REVERSED_RANGE),
        ("صورتحساب از ۱ آبان تا ۱ آذر ۱۴۰۵", None, NEED_RANGE),
        ("صورتحساب رو نشون بده", None, None),
    ],
)
def test_statement_request_from_home(agent, words, dates, reply):
    app = RecordingApp()
    chat = (
        StepChat(
            [
                call("find_features", request=words),
                call("start_task", feature="account_statement", request=words, second=None),
            ]
        )
        if agent == "react"
        else FakeChat([{"choice": "account_statement"}])
    )
    graph = build_agent(
        Tools(
            chat,
            FeatureIndex(PROFILE["features"], FakeEmbeddings()),
            Navigator(PROFILE),
            FixtureLookups(),
            app,
            app.current_screen,
        ),
        agent,
    )
    result = graph.invoke(
        new_request("statement-home", words), {"configurable": {"thread_id": "statement-home"}}
    )
    if reply:
        assert result["reply"] == reply
        assert app.sent == []
        return
    assert app.current_screen() == "S-016"
    fills = [arguments["values"] for operation, arguments in app.sent if operation == "fill_form"]
    assert fills == ([dates] if dates else [])
    if dates:
        assert result["reply"] == replies.FORM_VALUES_ENTERED
        assert [operation for operation, _ in app.sent] == ["navigate", "fill_form"]


def test_statement_export_request_on_open_ledger_reaches_export_form():
    app = RecordingApp("S-016")
    form = CurrentForm("S-016", list(STATEMENT_DATES))
    graph = build_agent(
        Tools(
            FakeChat([{"choice": "statement_request"}, {}]),
            FeatureIndex(PROFILE["features"], FakeEmbeddings()),
            Navigator(PROFILE),
            FixtureLookups(),
            app,
            app.current_screen,
            observed=lambda: form.observation,
        ),
        "workflow",
    )
    words = f"درخواست صورتحساب {STATEMENT_RANGE} با قالب PDF"
    result = graph.invoke(
        new_request("statement-export", words), {"configurable": {"thread_id": "statement-export"}}
    )
    assert result["plan"]["intent"] == "statement_request"
    assert app.sent == [("navigate", {"destination": "S-086"})]


@pytest.mark.parametrize("agent", ["workflow", "react"])
@pytest.mark.parametrize(
    "words",
    [
        f"انتقال وجه خودکار {STATEMENT_RANGE} تنظیم کن",
        f"{STATEMENT_RANGE} انتقال وجه خودکار تنظیم کن",
        "انتقال وجه خودکار را از تاریخ ۱۴۰۵/۰۸/۰۱ تا تاریخ ۱۴۰۵/۰۹/۰۱ تنظیم کن",
    ],
)
def test_recurring_transfer_request_on_open_ledger_reaches_schedule_form(agent, words):
    app = RecordingApp("S-016")
    form = CurrentForm("S-016", list(STATEMENT_DATES))
    embeddings = FakeEmbeddings()
    title_index = embeddings.titles.index("درخواست انتقال وجه خودکار")
    embeddings.titles[title_index] = "انتقال وجه خودکار"
    chat = (
        StepChat(
            [
                call("find_features", request=words),
                call("start_task", feature="recurring_transfer", request=words, second=None),
                {},
                call("ask_user", question="عنوان چیست؟"),
            ]
        )
        if agent == "react"
        else FakeChat([{"choice": "recurring_transfer"}, {}])
    )
    graph = build_agent(
        Tools(
            chat,
            FeatureIndex(PROFILE["features"], embeddings),
            Navigator(PROFILE),
            FixtureLookups(),
            app,
            app.current_screen,
            observed=lambda: form.observation,
        ),
        agent,
    )
    result = graph.invoke(
        new_request("schedule-from-ledger", words), {"configurable": {"thread_id": "schedule-from-ledger"}}
    )
    assert result["plan"]["intent"] == "recurring_transfer"
    assert app.sent == [("navigate", {"destination": "S-181"})]

"""Existing graph turns can fill and correct the current replica form without authorizing it."""

import pytest
from agent_fakes import PROFILE, FakeChat, FakeEmbeddings

from assistant import replies
from assistant.agent_nodes import Tools
from assistant.agent_state import new_request
from assistant.intent import FeatureIndex
from assistant.lifecycle import next_input
from assistant.lookups import FixtureLookups
from assistant.navigator import Navigator
from assistant.react_graph import build_agent


class CurrentForm:
    def __init__(self, screen: str, refs: list[str], modal: str | None = None) -> None:
        self.observation = {
            "screen": screen,
            "fields": [{"ref": ref, "value": ""} for ref in refs],
            "modal": modal,
        }
        self.calls: list[tuple[str, dict]] = []

    def send(self, operation: str, arguments: dict) -> dict:
        assert operation in {"fill_form", "show_review"}
        self.calls.append((operation, arguments))
        if operation == "fill_form":
            for field in self.observation["fields"]:
                ref = field["ref"]
                if ref in {"schedule-start", "login-username"} and ref in arguments["values"]:
                    field["value"] = arguments["values"][ref]
        return {"outcome": "succeeded", "observation": self.observation}


@pytest.mark.parametrize("agent", ["workflow", "react"])
def test_dictated_cvv_expiry_and_correction_stay_on_the_card_transfer_review(agent: str) -> None:
    form = CurrentForm("S-176", ["card-transfer-cvv2", "card-transfer-expiry"])
    chat = FakeChat(
        [{"card-transfer-cvv2": "12", "card-transfer-expiry": "8/1407"}, {"card-transfer-cvv2": "19"}]
    )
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
    words = "سی وی وی صفر یک دو و تاریخ انقضا ماه هشت سال هزار و چهارصد و هفت"
    result = graph.invoke(
        next_input(start, "voice-entry", words)
        | {"task_state": start["task_state"], "report": start["report"]},
        config,
    )
    assert result["turns"][-1]["text"] == words
    assert result["reply"] == replies.REVIEW_OPEN
    correction = "نه، سی وی وی صفر یک نه"
    result = graph.invoke(next_input(result, "voice-entry", correction), config)
    assert result["report"]["state"] == "review"
    assert result["turns"][-1]["text"] == correction
    assert form.calls == [
        (
            "fill_form",
            {"form": "S-176", "values": {"card-transfer-cvv2": "012", "card-transfer-expiry": "0807"}},
        ),
        ("show_review", {}),
        ("fill_form", {"form": "S-176", "values": {"card-transfer-cvv2": "019"}}),
        ("show_review", {}),
    ]
    assert result["report"]["steps"][-2]["arguments"]["values"] == {"card-transfer-cvv2": "019"}
    result = graph.invoke(next_input(result, "voice-entry", "تایید کن"), config)
    assert result["reply"] == replies.CONFIRM_BY_TOUCH
    assert len(form.calls) == 4


@pytest.mark.parametrize(
    ("screen", "ref", "words", "read", "expected", "modal"),
    [
        ("S-135", "secret-new", "پین جدید صفر یک دو سه", "123", "0123", None),
        ("S-135", "otp-code", "کد تایید صفر پنج چهار سه دو", "5432", "05432", "otp-code"),
        ("S-027", "login-password", "رمز ورود SampleMock وارد کن", "SampleMock", "SampleMock", None),
        ("S-027", "login-username", "نام کاربری SampleMock وارد کن", "SampleMock", "SampleMock", None),
        ("S-181", "schedule-start", "تاریخ شروع ۱۴۰۵/۹/۱ وارد کن", "۱۴۰۵/۹/۱", "1405/09/01", None),
    ],
)
def test_current_form_text_categories(screen, ref, words, read, expected, modal) -> None:
    app = CurrentForm(screen, [ref], modal)
    graph = build_agent(
        Tools(
            FakeChat([{ref: read}]),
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

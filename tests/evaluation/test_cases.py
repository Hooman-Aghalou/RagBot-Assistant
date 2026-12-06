"""Checks both evaluation case files: their format, their labels, their counts and the freeze.

Runs in CI with no network. The held-out file is frozen: its SHA-256 must equal the one recorded
in decision D-027 (which replaced D-025's), so changing a held-out case needs a visible decision
and a fresh run.
"""

import hashlib
import json
import re
from collections import Counter
from pathlib import Path

import pytest

from assistant.agent_nodes import plan_for
from assistant.intent import KNOWLEDGE, NOT_SURE
from assistant.lookups import FixtureLookups, source_of
from assistant.navigator import HOME, Navigator, Requirement
from assistant.words import INTERBANK_METHOD, options, when

FOLDER = Path("tests/evaluation")
DECISION = Path("docs/decisions/0031-real-looking-mock-data.md")  # the hash since D-031
PROFILE = json.loads(Path("app_profiles/replica.profile.json").read_text(encoding="utf-8"))
FEATURES = {item["intent"]: item for item in PROFILE["features"]}
NAVIGATOR = Navigator(PROFILE)
LOOKUPS = FixtureLookups()
TAGS = {
    "unambiguous",
    "e2e",
    "missing",
    "ambiguous",
    "not_found",
    "typed_number",
    "option",
    "correction",
    "knowledge",
    "not_sure",
    "wallet_vs_bank",
    "colloquial",
}
ENDS = {"ready_for_user", "completed", "created", "clarifying", "failed"}
OPTION = "option:"
IBAN = re.compile(r"IR\d{24}")
# The held-out correction cases, by what the later turn changes.
CORRECTED = {"amount": ["H-138", "H-141", "H-143"], "source": ["H-139", "H-142"], "recipient": ["H-140"]}
HELDOUT_AT_LEAST = {
    "unambiguous": 80,
    "e2e": 60,
    "missing": 10,
    "ambiguous": 6,
    "not_found": 4,
    "typed_number": 4,
    "option": 6,
    "correction": 6,
    "knowledge": 8,
    "not_sure": 6,
    "wallet_vs_bank": 6,
    "colloquial": 20,
}


def read(name: str) -> list[dict]:
    """One case file."""
    return json.loads((FOLDER / name).read_text(encoding="utf-8"))


def requirements(intent: str, values: dict | None = None) -> dict:
    """The feature's requirements from Home, by ref: what the agent will ask for, given the values
    chosen (a weekly transfer also needs its day)."""
    plan = plan_for(NAVIGATOR, HOME, FEATURES[intent], values)
    return {item.ref: item for item in plan.requirements}


def keys(lookup: str) -> list[str]:
    """Every record key the lookup offers."""
    return [item.key for item in LOOKUPS.candidates(lookup)]


def choice_keys(item: Requirement, expect: dict) -> list[str]:
    """The keys a choice offers, given the case's values (a weekly day follows the frequency)."""
    found = when(expect["values"])[1].get(item.ref) or options(item.screen, item.ref, LOOKUPS)
    return [option["key"] for option in found]


def typed(lookup: str, value: object) -> bool:
    """A contacts value the user typed: a card, account or wallet number, or an IBAN."""
    return (
        source_of(lookup) == "contacts"
        and isinstance(value, str)
        and (value.isdigit() or IBAN.fullmatch(value) is not None)
    )


def money_ok(value: object) -> bool:
    """A whole number of rials, as the agent keeps it: an int and the unit, nothing else."""
    return (
        isinstance(value, dict)
        and set(value) == {"value", "unit"}
        and type(value["value"]) is int
        and (value["unit"] == "IRR")
    )


def normal(text: str) -> str:
    """For the overlap check: no spaces or ZWNJ, Persian ی and ک, Latin digits."""
    text = text.replace(" ", "").replace("‌", "").replace("ي", "ی").replace("ك", "ک")
    return text.translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹", "0123456789"))


def check_case(case: dict, prefix: str) -> None:
    """One case: its shape, tags, intent, values, end and option turns."""
    assert set(case) == {"id", "tags", "turns", "expect"}, case
    assert re.fullmatch(prefix + r"-\d{3}", case["id"]), case["id"]
    assert case["tags"] and set(case["tags"]) <= TAGS, case["id"]
    assert case["turns"] and all(isinstance(turn, str) and turn.strip() for turn in case["turns"]), case["id"]
    expect = case["expect"]
    assert set(expect) == {"intent", "values", "end", "asks"} and expect["end"] in ENDS, case["id"]
    assert expect["asks"] == [] or expect["end"] == "clarifying", case["id"]
    if "unambiguous" in case["tags"]:
        assert len(case["turns"]) == 1 and expect["intent"] in FEATURES, case["id"]
    if expect["intent"] in (KNOWLEDGE, NOT_SURE):
        assert expect["values"] == {} and expect["asks"] == [] and expect["end"] == "created", case["id"]
        return
    assert expect["intent"] in FEATURES, case["id"]
    wanted = requirements(expect["intent"], expect["values"])
    assert set(expect["values"]) <= set(wanted) and set(expect["asks"]) <= set(wanted), case["id"]
    for ref, value in expect["values"].items():
        item = wanted[ref]
        if item.type == "money":
            assert money_ok(value), (case["id"], ref)
        elif item.lookup is not None:
            assert value in keys(item.lookup) or typed(item.lookup, value), (case["id"], ref)
        else:
            assert isinstance(value, str) and value.strip(), (case["id"], ref)
    if "e2e" in case["tags"]:
        if FEATURES[expect["intent"]]["form"] is None:
            assert expect["end"] == "completed", case["id"]
        else:
            required = set(wanted)
            if expect["intent"] == "interbank_transfer":
                # These cases predate #238. Keep checking their original complete field set.
                required.discard(INTERBANK_METHOD)
            assert set(expect["values"]) == required and expect["end"] == "ready_for_user", case["id"]
    for turn in case["turns"][1:]:
        if turn.startswith(OPTION):
            ref = turn[len(OPTION) :]
            field, _, key = ref.partition("=")
            item = wanted.get(field)
            allowed = [] if item is None else keys(item.lookup) if item.lookup else choice_keys(item, expect)
            fits = key in allowed
            assert ref in FEATURES or fits, (case["id"], turn)


@pytest.mark.parametrize(("name", "prefix"), [("heldout.json", "H"), ("tuning.json", "T")])
def test_every_case_has_the_format_and_valid_labels(name: str, prefix: str) -> None:
    cases = read(name)
    assert len({case["id"] for case in cases}) == len(cases)
    for case in cases:
        check_case(case, prefix)


def money_features() -> list[str]:
    """Every feature with a money requirement."""
    return [intent for intent in FEATURES if any(r.type == "money" for r in requirements(intent).values())]


def test_the_heldout_set_has_every_required_count() -> None:
    cases = read("heldout.json")
    tags = Counter(tag for case in cases for tag in case["tags"])
    intents = Counter(case["expect"]["intent"] for case in cases)
    assert len(cases) >= 100
    assert all(tags[tag] >= least for tag, least in HELDOUT_AT_LEAST.items()), tags
    assert all(intents[intent] >= 1 for intent in FEATURES), set(FEATURES) - set(intents)
    for intent in money_features():
        mine = [case for case in cases if case["expect"]["intent"] == intent]
        assert len(mine) >= 3 and any("e2e" in case["tags"] for case in mine), intent
    kinds = set()
    for case in cases:
        if "typed_number" in case["tags"]:
            wanted = requirements(case["expect"]["intent"])
            kinds |= {
                wanted[ref].lookup.split(".")[-1]
                for ref, value in case["expect"]["values"].items()
                if wanted[ref].lookup and typed(wanted[ref].lookup, value)
            }
    assert {"card", "account", "iban"} <= kinds, kinds
    by_id = {case["id"]: case for case in cases}
    assert all("correction" in by_id[item]["tags"] for ids in CORRECTED.values() for item in ids)
    sides = {case["expect"]["intent"] for case in cases if "wallet_vs_bank" in case["tags"]}
    assert {"bill_payment", "wallet_bill", "mobile_top_up", "wallet_mobile_top_up"} <= sides, sides


def test_the_tuning_set_has_its_minimums() -> None:
    cases = read("tuning.json")
    tags = {tag for case in cases for tag in case["tags"]}
    intents = {case["expect"]["intent"] for case in cases}
    assert len(cases) >= 40
    assert tags == TAGS, TAGS - tags
    assert set(money_features()) <= intents, set(money_features()) - intents


def test_no_heldout_first_turn_appears_in_the_tuning_set() -> None:
    tuning = {normal(turn) for case in read("tuning.json") for turn in case["turns"]}
    shared = [case["id"] for case in read("heldout.json") if normal(case["turns"][0]) in tuning]
    assert shared == []


def test_the_heldout_set_is_frozen_at_the_hash_in_d031() -> None:
    recorded = re.search(r"SHA-256 `([0-9a-f]{64})`", DECISION.read_text(encoding="utf-8")).group(1)
    assert hashlib.sha256((FOLDER / "heldout.json").read_bytes()).hexdigest() == recorded


# The conversation sets (D-035): every turn has an outcome a person can see.
CONVERSATION_TAGS = {
    "switch", "correction", "reference", "chat", "cancel", "only_looking", "bare_answer",
    "confirm_request", "secret", "two_tasks", "not_sure", "pause",
}  # fmt: skip
TURN_ENDS = {"asking", "not_sure", "switch", "review", "page", "cancelled", "idle", "paused"}
SAYS = {"chat", "cancelled", "confirm_refused", "secret_refused", "nothing_open", "second_task"}
EXPECT_KEYS = {"end", "intent", "values", "asks", "says", "again", "secret"}
SWITCH_REFS = {"switch=yes", "switch=no", "cancel"}
CONVERSATIONS_AT_LEAST = {
    "switch": 8, "correction": 6, "reference": 5, "chat": 6, "cancel": 6, "only_looking": 2,
    "bare_answer": 4, "confirm_request": 3, "secret": 3, "two_tasks": 2, "not_sure": 2, "pause": 2,
}  # fmt: skip
CONVERSATION_DECISION = Path("docs/decisions/0035-frozen-conversation-set.md")


def check_conversation(conversation: dict, prefix: str) -> None:
    """One conversation: its shape, tags and every turn's expected outcome."""
    assert set(conversation) == {"id", "tags", "turns"}, conversation
    assert re.fullmatch(prefix + r"-\d{3}", conversation["id"]), conversation["id"]
    assert conversation["tags"] and set(conversation["tags"]) <= CONVERSATION_TAGS, conversation["id"]
    for turn in conversation["turns"]:
        where = (conversation["id"], turn.get("say"))
        assert set(turn) <= {"say", "expect", "app_down"} and turn["say"].strip(), where
        expect = turn["expect"]
        assert set(expect) <= EXPECT_KEYS and expect["end"] in TURN_ENDS, where
        assert expect.get("says") in SAYS | {None}, where
        assert "asks" not in expect or expect["end"] == "asking", where
        assert "secret" not in expect or expect["secret"] in turn["say"], where
        if turn["say"].startswith(OPTION):
            ref = turn["say"][len(OPTION) :]
            assert ref in SWITCH_REFS or ref in FEATURES or "=" in ref, where
        intent = expect.get("intent")
        assert intent is None or intent in FEATURES, where
        if not intent:
            assert "values" not in expect and "asks" not in expect, where
            continue
        wanted = requirements(intent, expect.get("values", {}))
        for ref, value in expect.get("values", {}).items():
            item = wanted[ref]
            if item.type == "money":
                assert money_ok(value), where
            elif item.lookup is not None:
                assert value in keys(item.lookup) or typed(item.lookup, value), where
            elif item.type == "choice":
                assert value in choice_keys(item, {"values": expect["values"]}), where
            else:
                assert isinstance(value, str) and value.strip(), where


@pytest.mark.parametrize(
    ("name", "prefix"), [("conversations_heldout.json", "CH"), ("conversations_tuning.json", "CT")]
)
def test_every_conversation_has_the_format_and_valid_expectations(name: str, prefix: str) -> None:
    conversations = read(name)
    assert len({conversation["id"] for conversation in conversations}) == len(conversations)
    for conversation in conversations:
        check_conversation(conversation, prefix)


def test_the_conversation_sets_have_their_counts() -> None:
    heldout, tuning = read("conversations_heldout.json"), read("conversations_tuning.json")
    tags = Counter(tag for conversation in heldout for tag in conversation["tags"])
    assert len(heldout) >= 60 and len(tuning) >= 25
    assert all(tags[tag] >= least for tag, least in CONVERSATIONS_AT_LEAST.items()), tags
    assert {tag for conversation in tuning for tag in conversation["tags"]} == CONVERSATION_TAGS


def test_no_heldout_conversation_turn_appears_in_a_tuning_set() -> None:
    def said(name: str) -> set[str]:
        turns = [turn["say"] for conversation in read(name) for turn in conversation["turns"]]
        return {normal(turn) for turn in turns if not turn.startswith(OPTION)}

    tuning = said("conversations_tuning.json") | {
        normal(turn) for case in read("tuning.json") for turn in case["turns"]
    }
    # Short fixed words («لغو», «ادامه») may be shared; a sentence of the held-out set may not.
    shared = {turn for turn in said("conversations_heldout.json") & tuning if len(turn) > 8}
    assert shared == set()


def test_the_conversation_heldout_set_is_frozen_at_the_hash_in_d035() -> None:
    recorded = re.search(
        r"SHA-256 `([0-9a-f]{64})`", CONVERSATION_DECISION.read_text(encoding="utf-8")
    ).group(1)
    assert hashlib.sha256((FOLDER / "conversations_heldout.json").read_bytes()).hexdigest() == recorded

"""Exercise the real standalone process over HTTP with local model and bridge stand-ins."""

import json
import re
import time
from pathlib import Path
from tempfile import TemporaryDirectory
from uuid import uuid4

import httpx
import pytest
from jsonschema import Draft202012Validator
from samples import observation
from standalone_fakes import (
    PROFILE,
    SERVICES,
    assistant_command,
    bindings_at,
    demo_models,
    provider_command,
    started_server,
)

from assistant.app import create_standalone_app
from assistant.command_queue import CommandQueue
from assistant.graph_data import read_json
from assistant.lookups import FIXTURES
from tools.stand_in_app import StandInApp

API = "/assistant/v1"
HEADER = "X-Assistant-Session"
CONVERSATION = str(uuid4())
DEVICE = "synthetic-bridge"
CARD = "۲۵۰ هزار تومان به رضا کارت به کارت کن"
EXPECTED = {
    ("POST", f"{API}/messages"),
    ("GET", f"{API}/history"),
    ("POST", f"{API}/sessions/{{session_id}}/cancel"),
    ("POST", f"{API}/sessions/{{session_id}}/resume"),
    ("POST", f"{API}/results"),
}


@pytest.fixture(scope="module")
def api():
    scratch = Path("local/scratch")
    scratch.mkdir(parents=True, exist_ok=True)
    with (
        TemporaryDirectory(dir=scratch, prefix="standalone-") as folder,
        demo_models() as env,
        started_server(provider_command(FIXTURES)) as (provider, _),
    ):
        services = Path(folder) / "services.json"
        services.write_text(json.dumps(bindings_at(provider.base_url)), encoding="utf-8")
        with started_server(assistant_command(PROFILE, services), env) as (client, _):
            yield client


def contract_response(spec: dict, response: httpx.Response, path: str) -> dict:
    """Verifies the documented response against the JSON sent over the wire."""
    method = response.request.method.lower()
    entry = spec["paths"][path][method]["responses"][str(response.status_code)]
    if "$ref" in entry:
        entry = spec["components"]["responses"][entry["$ref"].rsplit("/", 1)[-1]]
    schema = entry["content"]["application/json"]["schema"]
    body = response.json()
    assert Draft202012Validator(schema | {"components": spec["components"]}).is_valid(body)
    return body


def test_standalone_advertises_only_the_supported_routes(api: httpx.Client) -> None:
    spec = api.get("/openapi.json").raise_for_status().json()
    assert {
        (method.upper(), path)
        for path, item in spec["paths"].items()
        for method in item
        if method in {"get", "post"}
    } == EXPECTED
    assert {
        (method, route.path)
        for route in create_standalone_app(PROFILE, SERVICES).routes
        for method in route.methods
        if route.path != "/openapi.json"
    } == EXPECTED | {
        ("GET", "/procedure/"),
        ("GET", "/procedure/studio.js"),
        ("GET", "/procedure/studio.css"),
        ("GET", "/procedure/state"),
        ("POST", "/procedure/pair"),
        ("POST", "/procedure/voice"),
        ("POST", "/procedure/verified"),
    }
    for method, path in EXPECTED:
        reply = api.request(
            method, path.replace("{session_id}", "absent"), json={} if method == "POST" else None
        )
        assert reply.status_code == 422
        contract_response(spec, reply, path)
    for operation in spec["x-planned-operations"]:
        path = re.sub(r"\{[^}]+\}", "example", operation["path"])
        assert api.request(operation["method"], path).status_code == 404
    assert api.get("/graph").status_code == 404
    assert api.get("/graph/state").status_code == 404
    assert api.post("/test-harness/v1/commands", json={}).status_code == 404
    print("PASS five standalone routes matched OpenAPI and development and planned routes returned 404")


def test_http_turns_and_bridge_results_stay_in_their_session(api: httpx.Client) -> None:
    spec = api.get("/openapi.json").raise_for_status().json()
    owner, other = uuid4().hex, uuid4().hex
    profile = read_json("replica.profile.json")
    bridges = {session: StandInApp(profile, CommandQueue(), DEVICE) for session in (owner, other)}
    idle = {"kind": "status", "task_state": "paused"}
    review_commands: dict[str, str] = {}

    def request(method: str, path: str, session: str, status: int = 200, **kwargs) -> dict:
        path_template = path.replace(owner, "{session_id}").replace(other, "{session_id}")
        reply = api.request(method, API + path, headers={HEADER: session}, **kwargs)
        assert reply.status_code == status, (method, path_template, status, reply.status_code)
        return contract_response(spec, reply, API + path_template)

    def history(session: str = owner) -> dict:
        return request("GET", "/history", session, params={"conversation_id": CONVERSATION})

    def resume(session: str = owner, *, seen: dict | None = None) -> dict:
        return request(
            "POST", f"/sessions/{session}/resume", session, json=seen or bridges[session].observation
        )

    def message(session: str, **said) -> dict:
        return {
            "request_id": uuid4().hex,
            "session_id": session,
            "conversation_id": CONVERSATION,
            "device_id": DEVICE,
            "user_context": {"user_ref": "synthetic-user", "locale": "fa-IR"},
            "observation": bridges[session].observation,
        } | said

    def drive_turn(session: str = owner, *, wait_for_command: bool = False) -> dict:
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            next_item = resume(session)
            if next_item["kind"] == "command":
                command = next_item["command"]
                assert (command["session_id"], command["device_id"]) == (session, DEVICE)
                if wait_for_command:
                    return command
                if command["operation"] == "show_review":
                    review_commands[session] = command["command_id"]
                request("POST", "/results", session, json=bridges[session].run(command))
            state = history(session)
            if not state["busy"] and not wait_for_command:
                return state
            time.sleep(0.02)
        pytest.fail("The standalone turn did not reach its next command or finish")

    def device_headers(session: str) -> dict:
        return {HEADER: session, "X-Procedure-Conversation": CONVERSATION}

    def voice(phase: str, **details) -> None:
        reply = api.post("/procedure/voice", headers=device_headers(owner), json={"phase": phase} | details)
        assert reply.status_code == 204

    def pair(session: str) -> str:
        return api.post("/procedure/pair", headers=device_headers(session)).raise_for_status().json()["token"]

    owner_token = pair(owner)
    other_token = pair(other)
    assert owner_token != other_token

    def viewer(token: str = owner_token) -> dict:
        reply = api.get("/procedure/state", headers={"X-Procedure-Pair": token}).raise_for_status()
        assert reply.headers["Cache-Control"] == "no-store"
        return reply.json()

    assert api.get("/procedure/state", headers=device_headers(owner)).status_code == 422
    assert api.post("/procedure/voice", headers={"X-Procedure-Pair": owner_token}).status_code == 422
    assert viewer()["phase"] == "idle"
    assert viewer()["limit_seconds"] == 60
    voice("recording")
    assert viewer()["phase"] == "recording"
    voice("discarded")
    voice("recording")
    voice("empty")
    assert history()["messages"] == []
    assert [event["kind"] for event in viewer()["events"]] == ["recording", "discarded", "recording", "empty"]
    voice("recording")
    voice("transcribing", elapsed_ms=60_000)
    assert viewer()["elapsed"] == 60 and viewer()["phase"] == "transcribing"
    assert (
        api.post(
            "/procedure/voice",
            headers=device_headers(owner),
            json={"phase": "transcribing", "elapsed_ms": 60_001},
        ).status_code
        == 422
    )
    voice("transcript", text=CARD)

    request("GET", "/history", owner, 422)
    request("POST", "/messages", owner, 422, json={})
    request("POST", "/results", owner, 422, json={})
    request("POST", f"/sessions/{owner}/resume", owner, 422, json={"screen": "S-026"})
    assert resume() == idle
    request("POST", "/messages", owner, json=message(owner, message=CARD))

    assert history(other)["current"] is None
    assert history(other)["messages"] == []
    assert resume(other, seen=observation(99, "S-211")) == idle
    assert request("POST", f"/sessions/{owner}/resume", other, 403, json=observation(99)) == {
        "detail": "session_mismatch"
    }
    request("POST", f"/sessions/{owner}/cancel", other, 403)
    request("POST", f"/sessions/{other}/cancel", other, 409)
    request("POST", "/messages", other, 403, json=message(owner, message=CARD))

    command = drive_turn(wait_for_command=True)
    result = bridges[owner].run(command)
    before = history()
    assert before["busy"]
    assert resume(other, seen=observation(100, "S-211")) == idle
    assert request("POST", "/messages", other, 409, json=message(other, message=CARD)) == {
        "detail": "turn_in_progress"
    }
    assert request("POST", "/results", other, 409, json=result) == {"detail": "unknown_command"}
    assert request("POST", "/results", owner, 409, json=result | {"observation": observation(0)}) == {
        "detail": "stale_result"
    }
    assert history() == before
    assert request("POST", "/results", owner, json=result) == idle
    assert request("POST", "/results", owner, json=result) == idle
    assert request("POST", "/results", other, 409, json=result) == {"detail": "unknown_command"}

    pending = drive_turn()
    question = pending["current"]
    assert question["kind"] == "clarification"
    assert question["fields"] == ["card-transfer-source"]
    assert viewer()["phase"] == "waiting"
    assert viewer()["choices"] == [option["label"] for option in question["options"]]
    option = {"question_id": question["question_id"], "ref": "card-transfer-source=card-1"}
    stale = option | {"question_id": "old"}
    assert request("POST", "/messages", owner, 409, json=message(owner, selection=stale)) == {
        "detail": "stale_question"
    }
    assert request("POST", "/messages", other, 409, json=message(other, selection=option)) == {
        "detail": "stale_question"
    }
    wrong_device = message(owner, selection=option) | {"device_id": "different-bridge"}
    assert request("POST", "/messages", owner, 409, json=wrong_device) == {"detail": "device_mismatch"}
    assert history() == pending

    request("POST", "/messages", owner, json=message(owner, selection=option))
    review = drive_turn()
    assert review["current"]["task_state"] == "ready_for_user"
    assert bridges[owner].screen == "S-176"
    assert review["steps"][-1] == {"operation": "show_review", "screen": "S-176", "outcome": "succeeded"}
    assert "2,500,000" in review["messages"][-1]["text"]
    assert "****3566" in review["messages"][-1]["text"]
    assert "****8880" in review["messages"][-1]["text"]
    trace = viewer()
    assert trace["phase"] == "ready"
    assert trace["choices"] == []
    assert trace["events"] == sorted(trace["events"], key=lambda event: event["at"])
    assert [event["text"] for event in trace["events"] if event["kind"] == "transcript"] == [CARD]
    actions = [event for event in trace["events"] if event["kind"] == "action"]
    assert actions[-1]["operation"] == "show_review" and actions[-1]["outcome"] == "succeeded"
    assert viewer(other_token)["events"] == []

    assert resume(other) == idle
    request("POST", "/messages", other, json=message(other, message=CARD))
    other_pending = drive_turn(other)
    assert other_pending["current"]["kind"] == "clarification"
    assert other_pending["current"]["question_id"] != question["question_id"]
    assert viewer() == trace
    assert viewer(other_token)["phase"] == "waiting"
    assert request("POST", "/messages", other, 409, json=message(other, selection=option)) == {
        "detail": "stale_question"
    }
    assert history(other) == other_pending
    assert history() == review

    def verified(session: str, review_command: str) -> int:
        return api.post(
            "/procedure/verified", headers={HEADER: session}, json={"review_command_id": review_command}
        ).status_code

    review_command = review_commands[owner]
    assert verified(other, review_command) == 404
    assert verified(owner, command["command_id"]) == 404  # successful navigation is not a review
    assert resume(owner, seen=observation(1_000, "S-026")) == idle
    assert viewer() == trace  # an observation that left the review is not completion
    assert verified(owner, review_command) == 204
    assert verified(owner, review_command) == 204
    assert history()["current"]["task_state"] == "completed"
    completed = viewer()
    assert completed["phase"] == "completed"
    assert [event["kind"] for event in completed["events"]].count("completed") == 1
    assert history(other) == other_pending
    request("POST", f"/sessions/{other}/cancel", other)
    assert drive_turn(other)["current"]["task_state"] == "cancelled"
    assert viewer() == completed
    request("POST", "/messages", owner, json=message(owner, message="تایید کن"))
    assert drive_turn()["current"]["task_state"] == "created"
    assert [event["kind"] for event in viewer()["events"]].count("completed") == 1

    print("PASS messages, history, resume, results and cancel on the standalone process")
    print("PASS invalid and stale inputs, session isolation, and review S-176 at 2,500,000 IRR")

"""Read-only presenter for one paired Android conversation, with device microphone updates."""

from collections.abc import Callable
from pathlib import Path
from secrets import token_urlsafe
from time import time
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Header, HTTPException, Response
from fastapi.responses import FileResponse
from pydantic import UUID4, BaseModel, Field

from assistant.agent_chat import AgentChat, Chats

STATIC = Path(__file__).parent / "static"
RECORDING_SECONDS = 12
Conversation = Annotated[UUID4, Header(alias="X-Procedure-Conversation")]
ViewerToken = Annotated[str, Header(alias="X-Procedure-Pair")]


class VoiceUpdate(BaseModel):
    phase: Literal["recording", "transcribing", "transcript", "discarded", "empty", "error"]
    text: str = Field(default="", max_length=4000)
    elapsed_ms: int = Field(default=0, ge=0, le=12_000)


def build_procedure_router(chats: Chats, session: Callable[..., str]) -> APIRouter:
    router = APIRouter(prefix="/procedure", include_in_schema=False)
    caller = Depends(session)
    tokens: dict[AgentChat, str] = {}
    paired: dict[str, AgentChat] = {}

    @router.get("/")
    def studio() -> FileResponse:
        return FileResponse(STATIC / "procedure.html", headers={"Referrer-Policy": "no-referrer"})

    @router.get("/studio.js")
    def script() -> FileResponse:
        return FileResponse(STATIC / "procedure.js", media_type="text/javascript")

    @router.get("/studio.css")
    def styles() -> FileResponse:
        return FileResponse(STATIC / "procedure.css", media_type="text/css")

    @router.get("/state")
    def state(token: ViewerToken, response: Response) -> dict:
        response.headers["Cache-Control"] = "no-store"
        with chats.lock:
            chat = paired.get(token)
            if chat is None:
                raise HTTPException(status_code=404, detail="unpaired")
            elapsed = 0
            phase, at, duration = chat.voice
            if phase == "recording":
                elapsed = time() - at
            elif phase == "transcribing":
                elapsed = duration / 1000
                if time() - at > 365:
                    phase = "idle"
            if phase == "recording" and elapsed >= RECORDING_SECONDS:
                phase = "idle"
            if chat.busy():
                phase = "planning"
            elif phase == "idle":
                if chat.pending is not None:
                    phase = "waiting"
                elif chat.task_state == "ready_for_user":
                    phase = "ready"
            return {"phase": phase, "elapsed": elapsed, "events": list(chat.procedure)}

    def get_chat(session_id: str, conversation: UUID4) -> AgentChat:
        key = (session_id, str(conversation))
        chat = chats.panels.get(key)
        if chat is None:
            chat = chats.panels[key] = chats.new_chat(*key)
        return chat

    @router.post("/pair")
    def pair(conversation: Conversation, response: Response, session_id: str = caller) -> dict:
        response.headers["Cache-Control"] = "no-store"
        with chats.lock:
            chat = get_chat(session_id, conversation)
            if chat not in tokens:
                token = token_urlsafe(24)
                tokens[chat] = token
                paired[token] = chat
            return {"token": tokens[chat]}

    @router.post("/voice", status_code=204)
    def voice(conversation: Conversation, update: VoiceUpdate, session_id: str = caller) -> None:
        with chats.lock:
            chat = get_chat(session_id, conversation)
            phase = update.phase if update.phase in {"recording", "transcribing"} else "idle"
            chat.voice = phase, time(), update.elapsed_ms
            if update.phase == "transcript":
                chat.trace(update.phase, text=update.text)
            else:
                chat.trace(update.phase)

    return router

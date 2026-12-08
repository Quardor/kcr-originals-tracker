"""WS /api/v1/ai/chat — chat protocol of §7 (JSON frames).

The browser never reaches this endpoint: kcr-backend authenticates the user,
opens the connection with its service token and the asserted identity headers,
and relays the frames. A connection without them is refused before ``accept``.
Every frame is validated by a Pydantic schema; invalid input closes the
connection with an ``error`` frame. History lives in the memory of the
connection only (§7), unless the frame carries a valid ``conversation_id``:
then the session comes from the process-wide registry keyed by
``(user_id, conversation_id)`` and outlives the connection, so a reconnect
with the same id continues the dialogue.
"""

from __future__ import annotations

import asyncio
import json
import logging
from collections.abc import AsyncIterator
from datetime import date
from typing import Annotated, Any

from fastapi import APIRouter, Depends, WebSocket, WebSocketDisconnect

from kcr_ml.api.deps import (
    get_settings,
    get_today,
    get_ws_data_source,
    get_ws_llm,
    opened_by_backend,
    principal_from_headers,
)
from kcr_ml.api.schemas.ws import (
    WsAssistantDelta,
    WsAssistantDone,
    WsDataMessage,
    WsServerMessage,
    WsToolStatus,
    WsUserMessage,
)
from kcr_ml.application.chat_service import ChatEvent, ChatSession, DataEvent, DeltaEvent, ToolStatusEvent
from kcr_ml.application.ports import DataSourcePort, LlmPort
from kcr_ml.application.session_registry import SessionRegistry
from kcr_ml.config import Settings
from kcr_ml.exceptions import AppError, ValidationFailedError

logger = logging.getLogger(__name__)

router = APIRouter()


def _serialize(event: ChatEvent) -> WsServerMessage:
    if isinstance(event, DeltaEvent):
        return WsAssistantDelta(content=event.content)
    if isinstance(event, ToolStatusEvent):
        return WsToolStatus(tool=event.tool)
    if isinstance(event, DataEvent):
        return WsDataMessage(
            title=event.table.title,
            columns=[column.label for column in event.table.columns],
            rows=[list(row) for row in event.table.rows],
        )
    return WsAssistantDone(message_id=event.message_id, total_tokens=event.total_tokens)


async def _send_error(websocket: WebSocket, error: AppError) -> None:
    body: dict[str, Any] = {"type": "error", **error.to_body()}
    await websocket.send_text(json.dumps(body, ensure_ascii=False))


async def _stream_turn(websocket: WebSocket, turn: AsyncIterator[ChatEvent]) -> None:
    async for event in turn:
        frame = _serialize(event).model_dump(mode="json", by_alias=True)
        await websocket.send_text(json.dumps(frame, ensure_ascii=False))


@router.websocket("/api/v1/ai/chat")
async def chat_endpoint(
    websocket: WebSocket,
    source: Annotated[DataSourcePort, Depends(get_ws_data_source)],
    llm: Annotated[LlmPort, Depends(get_ws_llm)],
    settings: Annotated[Settings, Depends(get_settings)],
    today: Annotated[date, Depends(get_today)],
) -> None:
    """One connection = one chat session with bounded in-memory history."""
    if not opened_by_backend(websocket, settings):
        await websocket.close(code=4401)
        return
    await websocket.accept()
    user_id = principal_from_headers(websocket.headers, settings).user_id
    registry: SessionRegistry | None = getattr(websocket.app.state, "chat_sessions", None)

    def new_session() -> ChatSession:
        return ChatSession(
            source,
            llm,
            today=today,
            history_limit=settings.ai_chat_history_limit,
            max_tool_iterations=settings.ai_max_tool_iterations,
            max_table_rows=settings.ai_max_table_rows,
            tool_history_chars=settings.ai_chat_tool_history_chars,
        )

    plain_session: ChatSession | None = None  # per-connection session (§7 default)
    try:
        while True:
            raw = await websocket.receive_text()
            try:
                message = WsUserMessage.model_validate_json(raw)
            except ValueError:
                await _send_error(websocket, ValidationFailedError("Invalid chat message frame"))
                await websocket.close(code=1008)
                return
            if message.conversation_id is not None and registry is not None:
                # The registry session survives this connection; the per-connection data
                # source does not — the session always rides the current connection's one.
                entry = registry.get_or_create((user_id, message.conversation_id), new_session)
                session: ChatSession = entry.session
                lock: asyncio.Lock | None = entry.lock
            else:
                if plain_session is None:
                    plain_session = new_session()
                session = plain_session
                lock = None
            try:
                if lock is not None:
                    # a second connection riding the same conversation waits its turn;
                    # attach rides the same lock, so it never rebinds the data source
                    # of a turn that is already in flight
                    async with lock:
                        session.attach(source)
                        await _stream_turn(websocket, session.handle(message.content))
                else:
                    await _stream_turn(websocket, session.handle(message.content))
            except AppError as error:
                # controlled failure of one turn: report and keep the connection
                await _send_error(websocket, error)
    except WebSocketDisconnect:
        pass

"""Unit tests of the WS chat endpoint: the per-session attach/turn race (2026-12-08 audit).

A registry session outlives its connection, so every frame rebinds the per-connection
data source via ``ChatSession.attach``. That rebind must ride the same per-session
``asyncio.Lock`` as the turns: a second connection to the same ``(user_id,
conversation_id)`` must not swap the source while the first connection's turn is
in flight. Both connections are driven in one event loop, so the interleaving is
deterministic — no sleeps, a gate event parks the first turn mid-flight.
"""

from __future__ import annotations

import asyncio
import json
from collections.abc import Sequence
from types import SimpleNamespace
from typing import Any

import pytest
from fastapi import WebSocketDisconnect
from starlette.datastructures import Headers

from kcr_ml.api.ws.chat import chat_endpoint
from kcr_ml.application.chat_service import ChatSession
from kcr_ml.application.ports import DataSourcePort, LlmMessage, StreamDone, TextDelta, ToolSpec
from kcr_ml.application.session_registry import SessionRegistry
from kcr_ml.exceptions import BackendUnavailableError
from tests.fakes import TODAY, FakeDataSource, backend_headers


class ScriptedSocket:
    """Minimal WebSocket double: scripted inbound frames, recorded outbound ones."""

    def __init__(self, headers: dict[str, str], registry: SessionRegistry, inbound: list[str]) -> None:
        # starlette Headers: the identity lookup is case-insensitive, like the real websocket
        self.headers = Headers(headers)
        self.app = SimpleNamespace(state=SimpleNamespace(chat_sessions=registry))
        self._inbound = list(inbound)
        self.sent: list[str] = []
        self.close_code: int | None = None

    async def accept(self) -> None:
        pass

    async def close(self, code: int = 1000) -> None:
        self.close_code = code

    async def receive_text(self) -> str:
        if not self._inbound:
            raise WebSocketDisconnect()  # the frame is processed; end the connection
        return self._inbound.pop(0)

    async def send_text(self, data: str) -> None:
        self.sent.append(data)


class GatedLlm:
    """LlmPort double: the first turn parks on an event until the test releases it."""

    def __init__(self, *, park_first_turn: bool = True) -> None:
        self.calls: list[list[LlmMessage]] = []
        self.turn_gate = asyncio.Event()
        self.park_first_turn = park_first_turn

    async def aclose(self) -> None:
        return None

    async def chat_stream(self, messages: Sequence[LlmMessage], tools: Sequence[ToolSpec] = ()) -> Any:
        self.calls.append([dict(message) for message in messages])
        if self.park_first_turn and len(self.calls) == 1:
            await self.turn_gate.wait()  # the turn is «in flight» until the gate opens
        yield TextDelta("готово")
        yield StreamDone(finish_reason="stop", total_tokens=1)


def recording_attach(monkeypatch: pytest.MonkeyPatch, log: list[DataSourcePort]) -> None:
    """Route ChatSession.attach through a log so tests observe when each rebind happens."""
    original = ChatSession.attach

    def wrapper(self: ChatSession, source: DataSourcePort) -> None:
        log.append(source)
        original(self, source)

    monkeypatch.setattr(ChatSession, "attach", wrapper)


def user_frame(content: str, conversation_id: str) -> str:
    return json.dumps({"type": "user_message", "content": content, "conversation_id": conversation_id})


async def test_attach_waits_for_the_in_flight_turn_of_the_same_session(
    settings: Any, monkeypatch: pytest.MonkeyPatch
) -> None:
    """A second connection on the same conversation cannot attach its source mid-turn.

    Regression for the audit race: attach used to run before the per-session lock
    was taken, so connection B re-bound the session's data source while connection
    A's turn was still streaming through the old one.
    """
    registry = SessionRegistry(ttl_seconds=600.0, max_sessions=10)
    llm = GatedLlm()
    source_a, source_b = FakeDataSource(today=TODAY), FakeDataSource(today=TODAY)
    headers = backend_headers(role="ADMIN", user_id=1)
    attach_log: list[DataSourcePort] = []
    recording_attach(monkeypatch, attach_log)

    sock_a = ScriptedSocket(headers, registry, [user_frame("вопрос 1", "conv-1")])
    sock_b = ScriptedSocket(headers, registry, [user_frame("вопрос 2", "conv-1")])
    task_a = asyncio.create_task(chat_endpoint(sock_a, source_a, llm, settings, TODAY))
    for _ in range(100):  # let A reach its LLM call: the turn is in flight, the lock is held
        if llm.calls:
            break
        await asyncio.sleep(0)
    assert len(llm.calls) == 1
    entry = registry.get_or_create((1, "conv-1"), lambda: pytest.fail("session must already exist"))
    assert entry.lock.locked()

    task_b = asyncio.create_task(chat_endpoint(sock_b, source_b, llm, settings, TODAY))
    for _ in range(10):  # let B run as far as it can get
        await asyncio.sleep(0)

    # the regression itself: B did not touch the session's data source while A's turn is in flight
    assert attach_log == [source_a]
    assert task_b.done() is False  # B is parked on the session lock
    assert sock_b.sent == []

    llm.turn_gate.set()  # A's turn finishes and releases the lock
    await asyncio.wait_for(asyncio.gather(task_a, task_b), timeout=5)

    # only then did B attach and run its own turn
    assert attach_log == [source_a, source_b]
    assert len(llm.calls) == 2
    # reconnect-continuity is unchanged: B's turn saw A's user/assistant exchange
    roles = [message["role"] for message in llm.calls[1]]
    assert roles == ["system", "user", "assistant", "user"]
    contents = [message["content"] for message in llm.calls[1][1:]]
    assert contents == ["вопрос 1", "готово", "вопрос 2"]
    assert len(registry) == 1
    assert json.loads(sock_b.sent[-1])["type"] == "assistant_done"


async def test_plain_session_needs_no_rebind(settings: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    """Without a conversation_id the behaviour is untouched: no registry, no cross-turn attach."""
    registry = SessionRegistry(ttl_seconds=600.0, max_sessions=10)
    llm = GatedLlm(park_first_turn=False)
    source = FakeDataSource(today=TODAY)
    headers = backend_headers(role="ADMIN", user_id=1)
    attach_log: list[DataSourcePort] = []
    recording_attach(monkeypatch, attach_log)

    sock = ScriptedSocket(headers, registry, [json.dumps({"type": "user_message", "content": "вопрос"})])
    await asyncio.wait_for(asyncio.create_task(chat_endpoint(sock, source, llm, settings, TODAY)), timeout=5)
    assert [json.loads(frame)["type"] for frame in sock.sent] == ["assistant_delta", "assistant_done"]
    assert attach_log == []  # the per-connection session was born attached; no rebind ever runs
    assert len(registry) == 0


async def test_error_inside_the_locked_section_releases_the_lock(settings: Any) -> None:
    """A controlled turn failure must not strand the session lock: the next attach+turn proceeds."""

    class FailingThenFineLlm:
        def __init__(self) -> None:
            self.calls: list[list[LlmMessage]] = []

        async def aclose(self) -> None:
            return None

        async def chat_stream(self, messages: Sequence[LlmMessage], tools: Sequence[ToolSpec] = ()) -> Any:
            self.calls.append([dict(message) for message in messages])
            if len(self.calls) == 1:
                yield TextDelta("начало")
                raise BackendUnavailableError("kcr-backend request failed")
            yield TextDelta("готово")
            yield StreamDone(finish_reason="stop", total_tokens=1)

    registry = SessionRegistry(ttl_seconds=600.0, max_sessions=10)
    llm = FailingThenFineLlm()
    source = FakeDataSource(today=TODAY)
    headers = backend_headers(role="ADMIN", user_id=1)
    sock = ScriptedSocket(headers, registry, [user_frame("вопрос 1", "conv-1"), user_frame("вопрос 2", "conv-1")])
    await asyncio.wait_for(asyncio.create_task(chat_endpoint(sock, source, llm, settings, TODAY)), timeout=5)
    assert [json.loads(frame)["type"] for frame in sock.sent] == [
        "assistant_delta",
        "error",
        "assistant_delta",
        "assistant_done",
    ]
    assert len(registry) == 1  # the same session served both frames (the second attach reused it)

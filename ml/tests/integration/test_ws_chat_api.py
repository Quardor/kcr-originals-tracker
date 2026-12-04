"""Integration: WebSocket chat protocol (§7) via the ASGI test client."""

from __future__ import annotations

import contextlib
import json
from datetime import date
from typing import Any

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from kcr_ml.api import deps
from kcr_ml.application.ports import StreamDone, ToolCall
from tests.fakes import TEST_INTERNAL_TOKEN, ScriptedLlm, backend_headers, text_script


def _receive_until(ws: Any, stop_type: str) -> list[dict[str, Any]]:
    frames: list[dict[str, Any]] = []
    while True:
        frame = json.loads(ws.receive_text())
        frames.append(frame)
        if frame["type"] in (stop_type, "error"):
            return frames


def test_chat_full_roundtrip(client: TestClient, llm_factory: Any, admin_headers: dict[str, str]) -> None:
    llm_factory(
        ScriptedLlm(
            [
                [ToolCall(id="c1", name="get_today_clients", arguments={}), StreamDone("tool_calls", None)],
                text_script("Этим клиентам нужен звонок сегодня.", tokens=33),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "Кому сегодня позвонить?"}))
        frames = _receive_until(ws, "assistant_done")
    types = [frame["type"] for frame in frames]
    assert types == ["tool_status", "data", "assistant_delta", "assistant_done"]
    assert frames[0]["tool"] == "get_today_clients"
    data = frames[1]
    assert data["title"] == "Клиенты"
    assert {row[0] for row in data["rows"]} == {"kcr_0002", "kcr_0008"}  # source numbers only
    assert frames[3]["totalTokens"] == 33


def test_chat_error_keeps_connection_open(client: TestClient, llm_factory: Any, admin_headers: dict[str, str]) -> None:
    from kcr_ml.application.ports import TextDelta
    from kcr_ml.exceptions import BackendUnavailableError

    class FailingLlm(ScriptedLlm):
        async def chat_stream(self, messages: Any, tools: Any = ()) -> Any:
            yield TextDelta("начало")
            raise BackendUnavailableError("kcr-backend request failed")

    llm_factory(FailingLlm())
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос"}))
        frames = _receive_until(ws, "error")
        assert frames[-1]["code"] == "BACKEND_UNAVAILABLE"
        # connection survives a controlled per-turn error
        ws.send_text(json.dumps({"type": "user_message", "content": "ещё вопрос"}))
        frames = _receive_until(ws, "error")
        assert frames[-1]["code"] == "BACKEND_UNAVAILABLE"


def test_chat_invalid_frame_closes_with_error(client: TestClient, admin_headers: dict[str, str]) -> None:
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text("не json вообще")
        frame = json.loads(ws.receive_text())
        assert frame["type"] == "error"
        assert frame["code"] == "VALIDATION_FAILED"
        # the server closes the connection afterwards; the transport then raises
        with contextlib.suppress(Exception):
            ws.receive_text()


def test_chat_uses_injected_today(
    app: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    """The WS endpoint takes «today» from the injectable get_today dependency (item 63)."""
    injected = date(2026, 1, 15)
    app.dependency_overrides[deps.get_today] = lambda: injected
    llm = llm_factory(ScriptedLlm([text_script("Принято.")]))
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос"}))
        _receive_until(ws, "assistant_done")
    system_message = llm.calls[0]["messages"][0]
    assert "Сегодня: 2026-01-15." in system_message["content"]


def test_chat_refuses_foreign_callers_before_accept(client: TestClient) -> None:
    no_headers: dict[str, str] = {}
    wrong_internal_token = backend_headers(internal_token="wrong-internal-token-0123456789abcdef")
    no_identity = {"Authorization": "Bearer access-token", "X-Internal-Token": TEST_INTERNAL_TOKEN}
    for headers in (no_headers, wrong_internal_token, no_identity):
        with (
            pytest.raises(WebSocketDisconnect) as exc_info,
            client.websocket_connect("/api/v1/ai/chat", headers=headers),
        ):
            pass
        assert exc_info.value.code == 4401


def test_chat_resolves_real_dependency_wiring(
    wired_app: Any, wired_client: TestClient, admin_headers: dict[str, str]
) -> None:
    """The real get_ws_data_source -> get_http_client chain resolves in the WebSocket scope.

    ``client`` replaces get_ws_data_source wholesale, so the chain below it never runs
    in the other tests.
    """
    llm = ScriptedLlm([text_script("Принято."), text_script("Ещё раз принято.")])
    wired_app.dependency_overrides[deps.get_llm] = lambda: llm
    wired_app.dependency_overrides[deps.get_ws_llm] = lambda: llm
    for _ in range(2):  # the shared client survives the teardown of a closed connection
        with wired_client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
            ws.send_text(json.dumps({"type": "user_message", "content": "вопрос"}))
            frames = _receive_until(ws, "assistant_done")
            assert frames[-1]["type"] == "assistant_done", frames[-1]
    assert wired_app.state.http_client.is_closed is False


def test_chat_real_wiring_refuses_foreign_callers(wired_client: TestClient) -> None:
    with (
        pytest.raises(WebSocketDisconnect) as exc_info,
        wired_client.websocket_connect("/api/v1/ai/chat", headers={}),
    ):
        pass
    assert exc_info.value.code == 4401

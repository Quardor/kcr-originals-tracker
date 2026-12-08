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


def test_chat_real_wiring_accepts_handshake_without_authorization(wired_app: Any, wired_client: TestClient) -> None:
    """The ws wiring no longer needs the Authorization header: identity headers suffice.

    ``get_ws_data_source`` authenticates tool calls by impersonation (service token +
    user id), so a handshake without the user JWT — present or absent — is accepted;
    previously a missing bearer token was refused with 4401 here.
    """
    headers = {k: v for k, v in backend_headers(role="ADMIN", user_id=1).items() if k != "Authorization"}
    llm = ScriptedLlm([text_script("Принято.")])
    wired_app.dependency_overrides[deps.get_llm] = lambda: llm
    wired_app.dependency_overrides[deps.get_ws_llm] = lambda: llm
    with wired_client.websocket_connect("/api/v1/ai/chat", headers=headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос"}))
        frames = _receive_until(ws, "assistant_done")
    assert frames[-1]["type"] == "assistant_done"


# --------------------------------------------------------------------------------------
# Flows for the tools added 2026-12-06 (one per operator question type)
# --------------------------------------------------------------------------------------


def test_chat_build_client_brief_flow(client: TestClient, llm_factory: Any, admin_headers: dict[str, str]) -> None:
    llm = llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(id="c1", name="build_client_brief", arguments={"client_id": 2}),
                    StreamDone("tool_calls", None),
                ],
                text_script("Клиент на этапе «Первый звонок», есть незакрытая претензия.", tokens=15),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "Собери краткую историю по клиенту перед звонком"}))
        frames = _receive_until(ws, "assistant_done")
    assert [frame["type"] for frame in frames] == ["tool_status", "assistant_delta", "assistant_done"]
    assert frames[0]["tool"] == "build_client_brief"
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "Клиент: Бета-Групп" in payload["facts"]
    assert "непередано 10 из 50 (20%)" in payload["facts"]  # numbers from the data source only


def test_chat_find_taken_in_work_flow(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm = llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(
                        id="c1",
                        name="find_taken_in_work",
                        arguments={"from_date": "2026-07-25", "to_date": "2026-07-31"},
                    ),
                    StreamDone("tool_calls", None),
                ],
                text_script("В конце июля взяли двух клиентов.", tokens=8),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(
            json.dumps(
                {
                    "type": "user_message",
                    "content": "Дай статус по всем клиентам, которых взяли в работу в конце июля 2026 года",
                }
            )
        )
        frames = _receive_until(ws, "assistant_done")
    assert frames[0]["tool"] == "find_taken_in_work"
    data = frames[1]
    assert data["title"].startswith("Клиенты, взятые в работу")
    assert {row[0] for row in data["rows"]} == {"kcr_0002", "kcr_0008"}  # default fake universe: 28 and 31 July
    assert any(row[5] in ("Первый звонок", "Второй звонок") for row in data["rows"])  # Russian stage labels
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert payload["total"] == 2


def test_chat_find_open_claims_flow(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    from kcr_ml.domain.model import ClaimListItemView, ClaimStatus

    fake_source.directory_claims = [
        ClaimListItemView(
            claim_id=1,
            client_id=2,
            kcr_code="kcr_0002",
            client_name="Бета-Групп",
            number="П-101",
            claim_date=date(2026, 10, 1),
            status=ClaimStatus.SENT,
        ),
        ClaimListItemView(
            claim_id=2,
            client_id=5,
            kcr_code="kcr_0005",
            client_name="Эпсилон",
            number="П-102",
            claim_date=date(2026, 10, 2),
            status=ClaimStatus.SATISFIED,
        ),
    ]
    llm_factory(
        ScriptedLlm(
            [
                [ToolCall(id="c1", name="find_open_claims", arguments={}), StreamDone("tool_calls", None)],
                text_script("Незакрытая претензия одна — у Бета-Групп.", tokens=11),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(
            json.dumps({"type": "user_message", "content": "Выдай список клиентов, по которым претензии не закрыты"})
        )
        frames = _receive_until(ws, "assistant_done")
    assert frames[0]["tool"] == "find_open_claims"
    data = frames[1]
    assert data["title"].startswith("Претензии")
    assert {row[0] for row in data["rows"]} == {"kcr_0002"}  # SATISFIED is closed — filtered out
    assert data["rows"][0][4] == "Направлена клиенту"


DEBT_QUESTION = (
    "Найди всех клиентов, у кого были не отправлены документы и сейчас процент не отправленных документов больше 10%"
)


def test_chat_find_untransferred_documents_flow(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(id="c1", name="find_untransferred_documents", arguments={"min_percent": 11}),
                    StreamDone("tool_calls", None),
                ],
                text_script("Четыре клиента с долей непереданных выше 11%.", tokens=9),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": DEBT_QUESTION}))
        frames = _receive_until(ws, "assistant_done")
    assert frames[0]["tool"] == "find_untransferred_documents"
    data = frames[1]
    assert data["title"].startswith("Были неотправленные документы")
    assert {row[0] for row in data["rows"]} == {"kcr_0001", "kcr_0002", "kcr_0006", "kcr_0010"}


# --------------------------------------------------------------------------------------
# Conversation-scoped sessions (2026-12-08): reconnects continue the dialogue
# --------------------------------------------------------------------------------------


def test_chat_conversation_id_continues_history_across_reconnects(
    app: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm = llm_factory(ScriptedLlm([text_script("Ответ один."), text_script("Ответ два.")]))
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос 1", "conversation_id": "conv-1"}))
        _receive_until(ws, "assistant_done")
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос 2", "conversation_id": "conv-1"}))
        _receive_until(ws, "assistant_done")
    # the second connection saw the first connection's user/assistant exchange
    second = llm.calls[1]["messages"]
    assert [message["role"] for message in second] == ["system", "user", "assistant", "user"]
    assert second[1]["content"] == "вопрос 1"
    assert second[2]["content"] == "Ответ один."
    assert second[-1]["content"] == "вопрос 2"
    assert len(app.state.chat_sessions) == 1  # one registry session for both connections


def test_chat_without_conversation_id_keeps_per_connection_history(
    app: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm = llm_factory(ScriptedLlm([text_script("Ответ один."), text_script("Ответ два.")]))
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос 1"}))
        _receive_until(ws, "assistant_done")
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос 2"}))
        _receive_until(ws, "assistant_done")
    # unchanged behaviour: a fresh connection starts with a clean history
    second = llm.calls[1]["messages"]
    assert [message["role"] for message in second] == ["system", "user"]
    assert len(app.state.chat_sessions) == 0  # the registry never grows


def test_chat_rejects_invalid_conversation_id_with_error_frame(
    app: Any, client: TestClient, admin_headers: dict[str, str]
) -> None:
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "вопрос", "conversation_id": "bad id!"}))
        frame = json.loads(ws.receive_text())
        assert frame["type"] == "error"
        assert frame["code"] == "VALIDATION_FAILED"
        with contextlib.suppress(Exception):
            ws.receive_text()  # the server closes the connection afterwards
    assert len(app.state.chat_sessions) == 0  # nothing was registered for the invalid id

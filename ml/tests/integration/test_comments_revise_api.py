"""Integration: POST /api/v1/ai/comments/revise (UC-6) — contract, roles, errors."""

from __future__ import annotations

import json
from typing import Any

from fastapi.testclient import TestClient

from tests.fakes import FakeDataSource, ScriptedLlm, text_script

CREATED_AT = "2026-11-05T12:00:00Z"
ORIGINAL = "поговорили с клиентом он сказал что завтра передаст оригиналы, ждём"

VALID_SECTIONS = json.dumps(
    {
        "topic": "Звонок о передаче оригиналов",
        "summary": "Клиент подтвердил: оригиналы переданы в бухгалтерию, отправит их завтра.",
        "client_position": None,
        "documents": None,
        "agreements": None,
        "deadlines": None,
        "next_actions": "Дождаться оригиналов и проверить комплектность.",
    },
    ensure_ascii=False,
)


def _item(**overrides: Any) -> dict[str, Any]:
    item: dict[str, Any] = {"eventId": None, "createdAt": None, "text": ORIGINAL}
    item.update(overrides)
    return item


def test_revise_requires_token(client: TestClient) -> None:
    response = client.post("/api/v1/ai/comments/revise", json={"clientId": 2, "items": [_item()]})
    assert response.status_code == 401
    assert response.json()["code"] == "AUTHENTICATION_REQUIRED"


def test_revise_single_draft_operator_no_date_heading(
    client: TestClient, operator_headers: dict[str, str], llm_factory: Any
) -> None:
    llm_factory(ScriptedLlm([text_script(VALID_SECTIONS)]))
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item()]},
        headers=operator_headers,
    )
    assert response.status_code == 200
    body = response.json()
    assert body["clientId"] == 2
    assert "generatedAt" in body
    (result,) = body["results"]
    assert result["status"] == "OK"
    assert result["eventId"] is None
    assert result["createdAt"] is None
    assert result["error"] is None
    # camelCase wire format, original text is not echoed
    assert set(result["sections"]) == {
        "topic",
        "summary",
        "clientPosition",
        "documents",
        "agreements",
        "deadlines",
        "nextActions",
    }
    assert ORIGINAL not in result["revisedText"]
    # draft without createdAt: no heading at all
    assert "Комментарий от" not in result["revisedText"]
    assert result["revisedText"].splitlines()[0] == "Тема: Звонок о передаче оригиналов"


def test_revise_admin_accepted(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script(VALID_SECTIONS)]))
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item()]},
        headers=admin_headers,
    )
    assert response.status_code == 200
    assert response.json()["results"][0]["status"] == "OK"


def test_revise_batch_echoes_created_at_and_uses_it_for_heading(
    client: TestClient, operator_headers: dict[str, str], llm_factory: Any
) -> None:
    llm_factory(ScriptedLlm([text_script(VALID_SECTIONS), text_script(VALID_SECTIONS)]))
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={
            "clientId": 2,
            "items": [
                _item(eventId=11, createdAt=CREATED_AT),
                _item(eventId=12, createdAt="2026-10-20T09:30:00Z"),
            ],
        },
        headers=operator_headers,
    )
    assert response.status_code == 200
    results = response.json()["results"]
    assert [r["eventId"] for r in results] == [11, 12]
    assert [r["createdAt"] for r in results] == [CREATED_AT, "2026-10-20T09:30:00Z"]
    # heading carries the backend-supplied date, never the current one
    assert results[0]["revisedText"].splitlines()[0] == "Комментарий от 05.11.2026"
    assert results[1]["revisedText"].splitlines()[0] == "Комментарий от 20.10.2026"


def test_revise_empty_items_is_400(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post("/api/v1/ai/comments/revise", json={"clientId": 2, "items": []}, headers=operator_headers)
    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_revise_blank_text_is_400(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item(text="   \n ")]},
        headers=operator_headers,
    )
    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_revise_overlong_text_is_400(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item(text="x" * 4001)]},
        headers=operator_headers,
    )
    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_revise_too_many_items_is_400(client: TestClient, operator_headers: dict[str, str]) -> None:
    items = [_item(eventId=n) for n in range(1, 52)]  # 51 > AI_REVISION_MAX_ITEMS=50
    response = client.post("/api/v1/ai/comments/revise", json={"clientId": 2, "items": items}, headers=operator_headers)
    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_revise_invalid_item_twice_is_item_error_not_request_error(
    client: TestClient, operator_headers: dict[str, str], llm_factory: Any
) -> None:
    llm_factory(ScriptedLlm([text_script(VALID_SECTIONS), text_script("мусор"), text_script("снова мусор")]))
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item(eventId=1), _item(eventId=2)]},
        headers=operator_headers,
    )
    assert response.status_code == 200
    results = response.json()["results"]
    assert [r["status"] for r in results] == ["OK", "ERROR"]
    assert results[0]["revisedText"] is not None
    assert results[1]["revisedText"] is None
    assert results[1]["sections"] is None
    assert results[1]["error"]["code"] == "LLM_INVALID_RESPONSE"
    assert results[1]["error"]["message"] == "LLM failed to produce a valid comment revision"


def test_revise_never_touches_data_source(
    client: TestClient, operator_headers: dict[str, str], llm_factory: Any, fake_source: FakeDataSource
) -> None:
    llm_factory(ScriptedLlm([text_script(VALID_SECTIONS)]))
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [_item(eventId=11, createdAt=CREATED_AT)]},
        headers=operator_headers,
    )
    assert response.status_code == 200
    assert fake_source.calls == []

"""Integration: letter templates catalog and draft generation (UC-6)."""

from __future__ import annotations

from fastapi.testclient import TestClient

MISSING_CONTACT = "[НЕ ЗАПОЛНЕНО: Контактное лицо]"


def test_templates_catalog_lists_variables(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/letters/templates", headers=admin_headers)
    assert response.status_code == 200
    templates = {template["id"]: template for template in response.json()["templates"]}
    assert {"debt_reminder", "call_followup", "claim_notice"} <= set(templates)
    keys = {variable["key"] for variable in templates["debt_reminder"]["variables"]}
    assert {"client_name", "kcr_code", "not_transferred", "percent"} <= keys


def test_draft_returns_confirmed_data_and_marks_gaps(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/letters/draft",
        json={"templateId": "debt_reminder", "clientId": 2},
        headers=operator_headers,
    )
    assert response.status_code == 200
    body = response.json()
    assert body["templateId"] == "debt_reminder"
    assert body["clientId"] == 2
    assert body["eventId"] is None
    assert body["subject"] == "Напоминание о передаче оригиналов документов (kcr_0002)"
    assert "Бета-Групп" in body["body"]
    assert "10 из 50 документов (20%)" in body["body"]
    assert MISSING_CONTACT in body["body"]
    assert body["missingVariables"] == ["Контактное лицо"]


def test_draft_uses_selected_call_event(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/letters/draft",
        json={"templateId": "call_followup", "clientId": 2, "eventId": 1},
        headers=operator_headers,
    )
    assert response.status_code == 200
    body = response.json()
    assert body["eventId"] == 1
    assert "дозвонились" in body["body"]
    assert "Передаст оригиналы до 20 ноября" in body["body"]


def test_draft_unknown_template_is_404(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/letters/draft",
        json={"templateId": "nope", "clientId": 2},
        headers=admin_headers,
    )
    assert response.status_code == 404
    assert response.json()["code"] == "RESOURCE_NOT_FOUND"


def test_letters_require_authentication(client: TestClient) -> None:
    response = client.get("/api/v1/ai/letters/templates")
    assert response.status_code == 401
    assert response.json()["code"] == "AUTHENTICATION_REQUIRED"


def test_no_send_endpoint_exists(client: TestClient, admin_headers: dict[str, str]) -> None:
    """Sending is out of scope: there is no endpoint that could send an email."""
    response = client.post("/api/v1/ai/letters/send", json={}, headers=admin_headers)
    assert response.status_code == 404

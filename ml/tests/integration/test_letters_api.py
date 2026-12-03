"""Integration: letters endpoints (UC-6) through the ASGI transport."""

from __future__ import annotations

from fastapi.testclient import TestClient

from tests.fakes import backend_headers

DRAFT_URL = "/api/v1/ai/letters/draft"
TEMPLATES_URL = "/api/v1/ai/letters/templates"


def test_templates_catalog(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get(TEMPLATES_URL, headers=admin_headers)

    assert response.status_code == 200
    templates = response.json()["templates"]
    assert [template["id"] for template in templates] == [
        "debt_reminder",
        "call_followup",
        "claim_notice",
    ]
    assert templates[0]["variables"]
    assert {"key", "label", "source"} <= set(templates[0]["variables"][0])


def test_draft_for_operator(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(
        DRAFT_URL,
        headers=operator_headers,
        json={"clientId": 2, "templateId": "debt_reminder"},
    )

    assert response.status_code == 200
    body = response.json()
    assert body["clientId"] == 2
    assert body["templateId"] == "debt_reminder"
    assert "Бета-Групп" in body["body"]
    assert isinstance(body["missing"], list)


def test_draft_with_explicit_call(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(
        DRAFT_URL,
        headers=admin_headers,
        json={"clientId": 2, "templateId": "call_followup", "eventId": 1},
    )

    assert response.status_code == 200
    assert response.json()["eventId"] == 1


def test_templates_require_internal_token(client: TestClient) -> None:
    response = client.get(TEMPLATES_URL)

    assert response.status_code == 401
    assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"


def test_foreign_internal_token_is_rejected(client: TestClient) -> None:
    headers = backend_headers(internal_token="wrong-internal-token-value-1234567890")
    response = client.get(TEMPLATES_URL, headers=headers)

    assert response.status_code == 401
    assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"


def test_unknown_template_returns_404(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(
        DRAFT_URL,
        headers=admin_headers,
        json={"clientId": 2, "templateId": "no_such_template"},
    )

    assert response.status_code == 404
    assert response.json()["code"] == "RESOURCE_NOT_FOUND"


def test_draft_payload_validation(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(
        DRAFT_URL,
        headers=admin_headers,
        json={"clientId": 0, "templateId": ""},
    )

    assert response.status_code == 400
    assert response.json()["code"] == "VALIDATION_FAILED"


def test_sending_is_not_available_in_kcr_ml(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post("/api/v1/ai/letters/send", headers=admin_headers, json={})

    assert response.status_code == 404

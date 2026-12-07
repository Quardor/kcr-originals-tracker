"""Integration: POST /api/v1/ai/letters/fill (letters spec §8)."""

from __future__ import annotations

import json
from typing import Any

from fastapi.testclient import TestClient

from tests.fakes import TEST_INTERNAL_TOKEN, ScriptedLlm, backend_headers, text_script

FILLED = json.dumps({"subject": "Тема письма", "body": "Добрый день, Иван Иванович!!!"})
REQUEST_BODY = {
    "templateSubject": "Тема {{organizationName}}",
    "templateBody": "Добрый день, {{contactFullName}}!!!",
    "facts": {"organizationName": "ООО «Ромашка»", "contactFullName": "Иван Иванович"},
}
DOXI_URL = "https://doxi.example.com/pay"
COURIER_ADDRESS = "г. Москва, ул. Свободы, д. 89, стр. 3"


def test_letter_fill_happy_path(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    """camelCase request on the wire, plain subject/body answer, one LLM call."""
    llm = llm_factory(ScriptedLlm([text_script(FILLED)]))
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY, headers=admin_headers)
    assert response.status_code == 200
    assert response.json() == {"subject": "Тема письма", "body": "Добрый день, Иван Иванович!!!"}
    assert len(llm.calls) == 1


def test_letter_fill_retry_then_success(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm = llm_factory(ScriptedLlm([text_script("Письмо готово!"), text_script(FILLED)]))
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY, headers=admin_headers)
    assert response.status_code == 200
    assert response.json()["body"] == "Добрый день, Иван Иванович!!!"
    assert len(llm.calls) == 2


def test_letter_fill_leftover_placeholder_is_502(
    client: TestClient, admin_headers: dict[str, str], llm_factory: Any
) -> None:
    leftover = json.dumps({"subject": "Тема", "body": "остался {{period}}"})
    llm = llm_factory(ScriptedLlm([text_script("мусор"), text_script(leftover)]))
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY, headers=admin_headers)
    assert response.status_code == 502
    body = response.json()
    assert body["code"] == "LLM_INVALID_RESPONSE"
    assert "timestamp" in body
    assert len(llm.calls) == 2


def test_letter_fill_without_internal_token_is_401(client: TestClient, llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script(FILLED)]))
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY)
    assert response.status_code == 401
    assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"


def test_letter_fill_wrong_internal_token_is_401(client: TestClient, llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script(FILLED)]))
    foreign = backend_headers(internal_token="wrong-internal-token-0123456789abcdef")
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY, headers=foreign)
    assert response.status_code == 401
    assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"


def test_letter_fill_internal_token_without_identity_is_ok(client: TestClient, llm_factory: Any) -> None:
    """The route guard checks only the service token; identity headers are not required (§8)."""
    llm_factory(ScriptedLlm([text_script(FILLED)]))
    headers = {"X-Internal-Token": TEST_INTERNAL_TOKEN}
    response = client.post("/api/v1/ai/letters/fill", json=REQUEST_BODY, headers=headers)
    assert response.status_code == 200
    assert response.json()["subject"] == "Тема письма"


def test_letter_fill_validation_error_is_400(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/ai/letters/fill",
        json={"templateSubject": "Тема", "facts": {}},
        headers=admin_headers,
    )
    assert response.status_code == 400
    body = response.json()
    assert body["code"] == "VALIDATION_FAILED"
    assert "templateBody" in body["message"]


# --------------------------------------------------------------------------------------
# Environment-backed values (doxiUrl, instructionUrl, courierAddress, postAddress)
# --------------------------------------------------------------------------------------


def test_letter_fill_missing_env_value_for_used_placeholder_is_500(
    client: TestClient, admin_headers: dict[str, str], llm_factory: Any
) -> None:
    """The settings fixture leaves every letter variable blank: a used one is a server misconfiguration."""
    llm = llm_factory(ScriptedLlm([text_script(FILLED)]))
    response = client.post(
        "/api/v1/ai/letters/fill",
        json={
            "templateSubject": "Тема {{organizationName}}",
            "templateBody": "Курьером: {{courierAddress}}",
            "facts": {"organizationName": "ООО «Ромашка»"},
        },
        headers=admin_headers,
    )
    assert response.status_code == 500
    body = response.json()
    assert body["code"] == "LETTER_ENV_NOT_CONFIGURED"
    assert "COURIER_ADDRESS" in body["message"]
    assert "timestamp" in body
    assert llm.calls == []


def test_letter_fill_missing_fact_is_422(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm = llm_factory(ScriptedLlm([text_script(FILLED)]))
    response = client.post(
        "/api/v1/ai/letters/fill",
        json={
            "templateSubject": "Тема {{organizationName}}",
            "templateBody": "Текст {{period}}",
            "facts": {"organizationName": "ООО «Ромашка»"},
        },
        headers=admin_headers,
    )
    assert response.status_code == 422
    body = response.json()
    assert body["code"] == "LETTER_FACT_MISSING"
    assert "period" in body["message"]
    assert "timestamp" in body
    assert llm.calls == []


def test_letter_fill_with_env_values_is_200(
    client: TestClient,
    settings: Any,
    admin_headers: dict[str, str],
    llm_factory: Any,
    monkeypatch: Any,
) -> None:
    """The route injects the configured environment values: they travel with the facts to the LLM."""
    monkeypatch.setattr(settings, "doxi_url", DOXI_URL)
    monkeypatch.setattr(settings, "courier_address", COURIER_ADDRESS)
    filled = json.dumps(
        {"subject": f"Оплата по {DOXI_URL}", "body": f"Курьером: {COURIER_ADDRESS}"}, ensure_ascii=False
    )
    llm = llm_factory(ScriptedLlm([text_script(filled)]))
    response = client.post(
        "/api/v1/ai/letters/fill",
        json={
            "templateSubject": "Оплата по {{doxiUrl}}",
            "templateBody": "Курьером: {{courierAddress}}",
            "facts": {},
        },
        headers=admin_headers,
    )
    assert response.status_code == 200
    assert response.json() == json.loads(filled)
    assert len(llm.calls) == 1

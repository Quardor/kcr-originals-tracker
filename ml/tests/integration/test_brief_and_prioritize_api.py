"""Integration: brief (UC-2) and prioritize (UC-3) endpoints."""

from __future__ import annotations

import json
from typing import Any

from fastapi.testclient import TestClient

from tests.fakes import ScriptedLlm, text_script

CRITERIA = json.dumps({"exclude_client_types": ["VIP"], "min_untransferred_percent": 25, "in_work": False})


def test_brief_returns_facts_and_summary(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script("Готовьте претензионную работу.")]))
    response = client.get("/api/v1/ai/clients/2/brief", headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["client"]["kcrCode"] == "kcr_0002"
    assert body["client"]["clientTypes"] == ["VIP"]
    assert body["documents"]["notTransferredDocuments"] == 10
    assert body["documents"]["percentNotTransferred"] == 20
    assert body["dynamics"]["category"] == "REAPPEARED"
    assert body["recentEvents"][0]["type"] == "CALL"
    assert body["claims"][0]["number"] == "П-101"
    assert body["summary"] == "Готовьте претензионную работу."


def test_brief_unknown_client_is_404(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/clients/999/brief", headers=admin_headers)
    assert response.status_code == 404
    assert response.json()["code"] == "RESOURCE_NOT_FOUND"


def test_prioritize_admin_flow(
    client: TestClient, admin_headers: dict[str, str], llm_factory: Any, fake_source: Any
) -> None:
    """The endpoint only extracts criteria: exact camelCase body, no None keys, no ranking fields."""
    llm = llm_factory(ScriptedLlm([text_script(CRITERIA)]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "Не VIP, непередано больше 25%, не в работе"},
        headers=admin_headers,
    )
    assert response.status_code == 200
    assert response.json() == {
        "criteria": {
            "excludeClientTypes": ["VIP"],
            "minUntransferredPercent": 25,
            "inWork": False,
        }
    }
    assert len(llm.calls) == 1  # one LLM call, no explanation pass
    assert fake_source.calls == []  # the directory is not scanned here


def test_prioritize_empty_criteria_is_ok(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script("{}")]))
    response = client.post("/api/v1/ai/prioritize", json={"prompt": "что-нибудь"}, headers=admin_headers)
    assert response.status_code == 200
    assert response.json() == {"criteria": {}}


def test_prioritize_invalid_llm_output_is_502(
    client: TestClient, admin_headers: dict[str, str], llm_factory: Any
) -> None:
    llm_factory(ScriptedLlm([text_script("мусор"), text_script("ещё мусор")]))
    response = client.post("/api/v1/ai/prioritize", json={"prompt": "кто"}, headers=admin_headers)
    assert response.status_code == 502
    assert response.json()["code"] == "LLM_INVALID_RESPONSE"

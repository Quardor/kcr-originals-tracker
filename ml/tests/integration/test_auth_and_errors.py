"""Integration: health, the backend internal token, identity headers and the error contract (§7)."""

from __future__ import annotations

from typing import Any

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from kcr_ml.api import deps
from tests.fakes import TEST_INTERNAL_TOKEN, ScriptedLlm, backend_headers, text_script

# GET and POST representatives of the live protected routes: brief (both roles)
# and prioritize (admin-only) — the internal token and role rules are the same
# guard on every router.
BRIEF_PATH = "/api/v1/ai/clients/2/brief"
PRIORITIZE_PATH = "/api/v1/ai/prioritize"


def test_health_is_public(client: TestClient) -> None:
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_protected_endpoints_require_backend_token(client: TestClient) -> None:
    for method, path in (("get", BRIEF_PATH), ("post", PRIORITIZE_PATH)):
        # (a) no headers at all
        response = getattr(client, method)(path)
        assert response.status_code == 401
        body = response.json()
        assert body["code"] == "INTERNAL_TOKEN_REJECTED"
        assert "timestamp" in body

        # (b) identity headers present, but the internal service token is wrong
        foreign = backend_headers(internal_token="wrong-internal-token-0123456789abcdef")
        response = getattr(client, method)(path, headers=foreign)
        assert response.status_code == 401
        assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"

        # (c) valid internal token, but no asserted user identity
        no_identity = {"Authorization": "Bearer access-token", "X-Internal-Token": TEST_INTERNAL_TOKEN}
        response = getattr(client, method)(path, headers=no_identity)
        assert response.status_code == 401
        assert response.json()["code"] == "INTERNAL_TOKEN_REJECTED"


def test_bearer_token_is_not_verified_here(client: TestClient, admin_headers: dict[str, str], llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script("{}")]))
    headers = backend_headers(token="not-a-jwt-at-all")
    response = client.post(PRIORITIZE_PATH, json={"prompt": "кто в приоритете"}, headers=headers)
    assert response.status_code == 200


def test_missing_bearer_token_is_rejected(client: TestClient) -> None:
    no_bearer = {k: v for k, v in backend_headers().items() if k != "Authorization"}
    response = client.get(BRIEF_PATH, headers=no_bearer)
    assert response.status_code == 401
    assert response.json()["code"] == "AUTHENTICATION_REQUIRED"


def test_internal_token_must_be_long_enough() -> None:
    from kcr_ml.config import Settings

    with pytest.raises(ValidationError):
        Settings(
            _env_file=None,
            kcr_backend_base_url="http://backend.test",
            auth_internal_token="short",
            llm_provider="api",
            llm_base_url="http://llm.test/v1",
            llm_api_key="test-key",
            llm_model="test-model",
        )


def test_prioritize_requires_admin(client: TestClient, operator_headers: dict[str, str]) -> None:
    response = client.post(PRIORITIZE_PATH, json={"prompt": "кто в приоритете"}, headers=operator_headers)
    assert response.status_code == 403
    assert response.json()["code"] == "ACCESS_DENIED"


def test_validation_error_returns_contract(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.post(PRIORITIZE_PATH, json={"prompt": ""}, headers=admin_headers)
    assert response.status_code == 400
    body = response.json()
    assert body["code"] == "VALIDATION_FAILED"
    assert body["message"]


def test_internal_error_body_has_timestamp(app: Any, admin_headers: dict[str, str]) -> None:
    """П. 63: тело INTERNAL_ERROR содержит timestamp по контракту §7."""

    def _broken_source() -> None:
        raise RuntimeError("data source exploded")

    app.dependency_overrides[deps.get_data_source] = _broken_source
    with TestClient(app, raise_server_exceptions=False) as broken_client:
        response = broken_client.get(BRIEF_PATH, headers=admin_headers)
    assert response.status_code == 500
    body = response.json()
    assert body["code"] == "INTERNAL_ERROR"
    assert body["message"] == "Internal server error"
    assert body["timestamp"]
    assert "detail" not in body


def test_unknown_route_returns_contract_404(client: TestClient) -> None:
    """П. 63: неизвестный маршрут отдаёт контракт, а не стандартный {"detail": …} FastAPI."""
    response = client.get("/api/v1/ai/definitely-not-a-route")
    assert response.status_code == 404
    body = response.json()
    assert body["code"] == "RESOURCE_NOT_FOUND"
    assert body["message"]
    assert body["timestamp"]
    assert "detail" not in body


def test_wrong_method_returns_contract(client: TestClient) -> None:
    response = client.get(PRIORITIZE_PATH)  # the route accepts POST only
    assert response.status_code == 405
    body = response.json()
    assert body["code"] == "VALIDATION_FAILED"
    assert body["message"]
    assert body["timestamp"]
    assert "detail" not in body


def test_missing_internal_token_returns_contract_401(client: TestClient) -> None:
    response = client.get(BRIEF_PATH)
    assert response.status_code == 401
    body = response.json()
    assert body["code"] == "INTERNAL_TOKEN_REJECTED"
    assert body["message"]
    assert body["timestamp"]
    assert "detail" not in body

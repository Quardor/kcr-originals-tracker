"""Unit tests of the WebSocket data-source wiring: impersonation headers (2026-12-08).

The ws chat outlives the JWT frozen at handshake (15 min TTL), so long dialogues
used to die with 401 on every tool call. Now ``get_ws_data_source`` builds
``BackendApiDataSource`` in impersonation mode: each request carries
``X-Internal-Token`` (from Settings) and ``X-Kcr-User-Id`` (from the handshake
identity headers) and no ``Authorization`` at all; the per-request HTTP source
keeps the bearer token. The wiring is verified here directly, against an
``httpx.MockTransport``.
"""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from typing import Any

import httpx
import pytest
from starlette.datastructures import Headers

from kcr_ml.api import deps
from kcr_ml.config import Settings
from kcr_ml.infrastructure.data.backend_api import BackendApiDataSource
from tests.fakes import TEST_INTERNAL_TOKEN

_Handler = Callable[[httpx.Request], Awaitable[httpx.Response]]


class _FakeWebSocket:
    """Just enough of a WebSocket for ``get_ws_data_source``: the headers mapping."""

    def __init__(self, headers: Headers) -> None:
        self.headers = headers


def _handshake(*, with_authorization: bool) -> Headers:
    """Identity headers kcr-backend sends when opening the chat connection."""
    headers = {
        "X-Internal-Token": TEST_INTERNAL_TOKEN,
        "X-Kcr-User-Id": "7",
        "X-Kcr-User-Role": "OPERATOR",
    }
    if with_authorization:
        headers["Authorization"] = "Bearer abc.def.gh"
    return Headers(headers)


def _recording_client(captured: list[httpx.Headers], base_url: str) -> httpx.AsyncClient:
    """Client whose transport records the headers of every request, then 404s
    (``get_client`` maps 404 to None — no payload contract needed)."""

    async def handler(request: httpx.Request) -> httpx.Response:
        captured.append(request.headers)
        return httpx.Response(404)

    return httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url=base_url)


async def _one_ws_source_request(settings: Settings, websocket: Any, captured: list[httpx.Headers]) -> None:
    """Run one tool call through a source built by the real ``get_ws_data_source``."""
    http_client = _recording_client(captured, settings.kcr_backend_base_url)
    generator = deps.get_ws_data_source(websocket, settings, http_client)
    source = await anext(generator)  # must not raise, even on a foreign handshake
    try:
        assert await source.get_client(1) is None
    finally:
        await generator.aclose()  # the dependency's own finally closes the source
        await http_client.aclose()


def test_principal_from_headers_accepts_handshake_without_authorization(settings: Settings) -> None:
    """The identity survives a handshake without the user JWT (token empty, not an error)."""
    principal = deps.principal_from_headers(_handshake(with_authorization=False), settings)
    assert (principal.user_id, principal.role, principal.token) == (7, "OPERATOR", "")


def test_principal_from_headers_still_parses_a_present_authorization(settings: Settings) -> None:
    """A handshake that does carry the JWT parses it as before."""
    principal = deps.principal_from_headers(_handshake(with_authorization=True), settings)
    assert principal.token == "abc.def.gh"


async def test_ws_source_sends_impersonation_headers(settings: Settings) -> None:
    """The ws source authenticates by impersonation, even when the handshake carries a JWT."""
    captured: list[httpx.Headers] = []
    websocket = _FakeWebSocket(_handshake(with_authorization=True))
    await _one_ws_source_request(settings, websocket, captured)

    headers = captured[0]
    assert headers["X-Internal-Token"] == settings.auth_internal_token == TEST_INTERNAL_TOKEN
    assert headers["X-Kcr-User-Id"] == "7"
    assert "authorization" not in headers


async def test_ws_source_without_authorization_is_wired_the_same(settings: Settings) -> None:
    """A handshake without Authorization changes nothing: same two impersonation headers."""
    captured: list[httpx.Headers] = []
    websocket = _FakeWebSocket(_handshake(with_authorization=False))
    await _one_ws_source_request(settings, websocket, captured)

    headers = captured[0]
    assert headers["X-Internal-Token"] == TEST_INTERNAL_TOKEN
    assert headers["X-Kcr-User-Id"] == "7"
    assert "authorization" not in headers


async def test_ws_source_dependency_stays_soft_on_a_foreign_handshake(settings: Settings) -> None:
    """No identity headers must not raise inside the dependency.

    The chat endpoint rejects such connections itself with 4401 before ``accept``;
    the source built here carries only the service token and is never used in
    practice — its requests would have no user id to act for.
    """
    captured: list[httpx.Headers] = []
    websocket = _FakeWebSocket(Headers({"Authorization": "Bearer abc.def.gh"}))
    await _one_ws_source_request(settings, websocket, captured)

    headers = captured[0]
    assert headers["X-Internal-Token"] == TEST_INTERNAL_TOKEN
    assert "X-Kcr-User-Id" not in headers
    assert "authorization" not in headers


async def test_http_source_sends_bearer_authorization(settings: Settings) -> None:
    """The per-request HTTP source keeps the old contract: «Authorization: Bearer <token>»."""
    captured: list[httpx.Headers] = []
    http_client = _recording_client(captured, settings.kcr_backend_base_url)
    source = BackendApiDataSource(settings.kcr_backend_base_url, "abc.def.gh", http_client)
    try:
        assert await source.get_client(1) is None
    finally:
        await source.aclose()
        await http_client.aclose()

    assert captured[0]["authorization"] == "Bearer abc.def.gh"


@pytest.mark.parametrize(
    ("kwargs", "expected"),
    [
        ({"internal_token": "svc-token", "user_id": 7}, {"X-Internal-Token": "svc-token", "X-Kcr-User-Id": "7"}),
        ({"internal_token": "svc-token"}, {"X-Internal-Token": "svc-token"}),
    ],
)
async def test_impersonation_mode_replaces_authorization(expected: dict[str, str], kwargs: dict[str, Any]) -> None:
    """Impersonation credentials replace Authorization entirely — no mixed header sets."""
    captured: list[httpx.Headers] = []
    http_client = _recording_client(captured, "http://backend.test")
    source = BackendApiDataSource("http://backend.test", client=http_client, **kwargs)
    try:
        assert await source.get_client(1) is None
    finally:
        await source.aclose()
        await http_client.aclose()

    headers = captured[0]
    for name, value in expected.items():
        assert headers[name] == value
    assert "authorization" not in headers

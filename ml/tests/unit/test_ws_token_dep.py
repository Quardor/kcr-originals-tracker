"""Unit tests of the WebSocket token dependency and its wiring into the data source.

Regression (2026-12-08): ``get_ws_token`` returned the Authorization header verbatim
(«Bearer <jwt>»), and ``BackendApiDataSource._get/_post`` prepend their own «Bearer » —
the backend received «Bearer Bearer <jwt>» and answered 401 to every WS tool call.
The shared conftest replaces ``get_ws_data_source`` wholesale, so the wiring is
verified here directly, against an ``httpx.MockTransport``.
"""

from __future__ import annotations

import httpx

from kcr_ml.api import deps
from kcr_ml.config import Settings
from kcr_ml.infrastructure.data.backend_api import BackendApiDataSource


class _FakeWebSocket:
    """Just enough of a WebSocket for ``get_ws_token``: the headers mapping."""

    def __init__(self, headers: dict[str, str]) -> None:
        self.headers = headers


def test_get_ws_token_strips_the_bearer_prefix() -> None:
    assert deps.get_ws_token(_FakeWebSocket({"authorization": "Bearer abc.def.gh"})) == "abc.def.gh"


def test_get_ws_token_missing_header_is_empty() -> None:
    assert deps.get_ws_token(_FakeWebSocket({})) == ""


def test_get_ws_token_bearer_without_token_is_empty() -> None:
    assert deps.get_ws_token(_FakeWebSocket({"authorization": "Bearer"})) == ""


def test_get_ws_token_foreign_scheme_is_empty() -> None:
    assert deps.get_ws_token(_FakeWebSocket({"authorization": "Token xyz"})) == ""


async def test_ws_data_source_sends_exactly_one_bearer_prefix(settings: Settings) -> None:
    """The token from ``get_ws_token`` reaches the backend with exactly one «Bearer » prefix.

    Built exactly as ``get_ws_data_source`` does (deps.py): the sliced token goes into
    ``BackendApiDataSource``, whose requests must carry «Bearer <token>» — not the
    doubled «Bearer Bearer <token>» the verbatim header used to produce.
    """
    captured: list[str] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        captured.append(request.headers["authorization"])
        return httpx.Response(404)  # get_client maps 404 to None — no payload contract needed

    websocket = _FakeWebSocket({"authorization": "Bearer abc.def.gh"})
    token = deps.get_ws_token(websocket)
    http_client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url=settings.kcr_backend_base_url)
    source = BackendApiDataSource(
        settings.kcr_backend_base_url, token, http_client, concurrency=settings.backend_concurrency
    )
    try:
        assert await source.get_client(1) is None
    finally:
        await http_client.aclose()

    assert captured == ["Bearer abc.def.gh"]

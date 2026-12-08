"""FastAPI dependencies: principal, per-request data source and LLM.

kcr-ml sits behind kcr-backend and answers to it alone (§8): every protected
endpoint requires the internal service token, and the acting user is the one
kcr-backend asserts in the identity headers. HTTP routes forward the user's
access token to kcr-backend verbatim (fresh per request); the chat WebSocket —
whose connection outlives the JWT frozen at handshake — authenticates its tool
calls by impersonation instead (service token + user id, §8). Data permissions
are decided by the backend either way, not duplicated here. The only public
endpoint (health) does not use these deps.
"""

from __future__ import annotations

import secrets
from collections.abc import AsyncIterator, Mapping
from datetime import date, datetime
from functools import lru_cache
from typing import Annotated
from zoneinfo import ZoneInfo

import httpx
from fastapi import Depends, Request, WebSocket
from starlette.requests import HTTPConnection

from kcr_ml.application.ports import LlmPort
from kcr_ml.config import Settings
from kcr_ml.domain.model import Principal
from kcr_ml.exceptions import AccessDeniedError, AppError, AuthenticationRequiredError, InternalTokenRejectedError
from kcr_ml.infrastructure.data.backend_api import BackendApiDataSource, create_backend_http_client
from kcr_ml.infrastructure.llm.factory import create_llm

INTERNAL_TOKEN_HEADER = "X-Internal-Token"
USER_ID_HEADER = "X-Kcr-User-Id"
USER_ROLE_HEADER = "X-Kcr-User-Role"
ROLES = ("ADMIN", "OPERATOR")


@lru_cache
def get_settings() -> Settings:
    """Application settings (single instance per process)."""
    return Settings()


def get_token(authorization: str | None) -> str:
    """Extract the bearer access token forwarded by kcr-backend."""
    if not authorization or not authorization.lower().startswith("bearer "):
        raise AuthenticationRequiredError("Missing bearer access token")
    return authorization[7:].strip()


def internal_token_accepted(internal_token: str | None, settings: Settings) -> bool:
    """Constant-time comparison of the service token; any input is safe to check."""
    return internal_token is not None and secrets.compare_digest(
        internal_token.encode("utf-8"), settings.auth_internal_token.encode("utf-8")
    )


def principal_from_headers(headers: Mapping[str, str], settings: Settings) -> Principal:
    """The acting user as asserted by kcr-backend; a foreign caller gets an error.

    ``authorization`` is optional here: HTTP requests always forward the user's
    bearer token (its presence is enforced by ``get_principal``), while the
    WebSocket handshake may omit it — the ws data source authenticates by
    impersonation, not by the JWT frozen at connect time. A present but
    malformed header is still rejected.
    """
    if not internal_token_accepted(headers.get(INTERNAL_TOKEN_HEADER), settings):
        raise InternalTokenRejectedError("Missing or invalid internal service token")
    user_id = headers.get(USER_ID_HEADER)
    role = headers.get(USER_ROLE_HEADER)
    if user_id is None or not user_id.isdigit() or role not in ROLES:
        raise InternalTokenRejectedError("Missing or invalid user identity headers")
    authorization = headers.get("authorization")
    return Principal(user_id=int(user_id), role=role, token=get_token(authorization) if authorization else "")


def require_internal_token(request: Request, settings: Annotated[Settings, Depends(get_settings)]) -> None:
    """Router-level guard: kcr-ml answers to kcr-backend only (§8)."""
    if not internal_token_accepted(request.headers.get(INTERNAL_TOKEN_HEADER), settings):
        raise InternalTokenRejectedError("Missing or invalid internal service token")


def get_principal(request: Request, settings: Annotated[Settings, Depends(get_settings)]) -> Principal:
    """Identity asserted by the authenticated kcr-backend request; HTTP keeps the bearer."""
    principal = principal_from_headers(request.headers, settings)
    if not principal.token:
        raise AuthenticationRequiredError("Missing bearer access token")
    return principal


def require_admin(principal: Annotated[Principal, Depends(get_principal)]) -> Principal:
    """UC-3/UC-5 are admin-only (§2)."""
    if not principal.is_admin:
        raise AccessDeniedError("Administrator role required")
    return principal


def get_http_client(
    connection: HTTPConnection,
    settings: Annotated[Settings, Depends(get_settings)],
) -> httpx.AsyncClient:
    """The one process-wide httpx client, created in the lifespan (item 41).

    ``HTTPConnection`` is the base of ``Request`` and ``WebSocket``, so the same
    dependency serves HTTP routes and the chat WebSocket.
    """
    client = getattr(connection.app.state, "http_client", None)
    if client is None:  # fallback for apps started without the lifespan
        client = create_backend_http_client(settings.kcr_backend_base_url)
        connection.app.state.http_client = client
    return client


async def get_data_source(
    principal: Annotated[Principal, Depends(get_principal)],
    settings: Annotated[Settings, Depends(get_settings)],
    http_client: Annotated[httpx.AsyncClient, Depends(get_http_client)],
) -> AsyncIterator[BackendApiDataSource]:
    """Per-request read-only data source acting as the current user.

    Wraps the shared HTTP client; the user's token travels per request.
    """
    source = BackendApiDataSource(
        settings.kcr_backend_base_url, principal.token, http_client, concurrency=settings.backend_concurrency
    )
    try:
        yield source
    finally:
        await source.aclose()


def get_llm(
    request: Request,
    settings: Annotated[Settings, Depends(get_settings)],
) -> LlmPort:
    """Process-wide LLM adapter (created in the app lifespan when available)."""
    llm = getattr(request.app.state, "llm", None)
    if llm is None:
        llm = create_llm(settings)
        request.app.state.llm = llm
    return llm


def get_today(settings: Annotated[Settings, Depends(get_settings)]) -> date:
    """Current date in the configured business zone (injectable seam for tests).

    ``date.today()`` cannot take a zone, so the same value is derived from
    ``datetime.now`` — the "today" of ``BUSINESS_ZONE``, not of the machine.
    """
    return datetime.now(ZoneInfo(settings.business_zone)).date()


# --------------------------------------------------------------------------------------
# WebSocket (kcr-backend opens the chat with regular HTTP headers, §8)
# --------------------------------------------------------------------------------------


def opened_by_backend(websocket: WebSocket, settings: Settings) -> bool:
    """True when the connection carries the service token and the asserted identity."""
    try:
        principal_from_headers(websocket.headers, settings)
    except AppError:
        return False
    return True


async def get_ws_data_source(
    websocket: WebSocket,
    settings: Annotated[Settings, Depends(get_settings)],
    http_client: Annotated[httpx.AsyncClient, Depends(get_http_client)],
) -> AsyncIterator[BackendApiDataSource]:
    """Per-connection read-only data source acting on behalf of the handshake user.

    The chat outlives the JWT frozen when kcr-backend opened the connection
    (15 min TTL), so tool calls do not forward it: the source authenticates by
    impersonation — the service token plus the user id asserted in the
    handshake; the backend takes the role from its DB per request. The
    dependency stays soft on a foreign caller: ``opened_by_backend`` rejects
    the connection with 4401 before ``accept``, so the source built without a
    user id is never used.
    """
    try:
        user_id: int | None = principal_from_headers(websocket.headers, settings).user_id
    except AppError:
        user_id = None
    source = BackendApiDataSource(
        settings.kcr_backend_base_url,
        client=http_client,
        internal_token=settings.auth_internal_token,
        user_id=user_id,
        concurrency=settings.backend_concurrency,
    )
    try:
        yield source
    finally:
        await source.aclose()


def get_ws_llm(
    websocket: WebSocket,
    settings: Annotated[Settings, Depends(get_settings)],
) -> LlmPort:
    """Process-wide LLM adapter for WebSocket connections."""
    llm = getattr(websocket.app.state, "llm", None)
    if llm is None:
        llm = create_llm(settings)
        websocket.app.state.llm = llm
    return llm

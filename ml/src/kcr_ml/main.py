"""Application factory: routers, WebSocket, exception handlers, lifespan."""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from kcr_ml.api.deps import get_settings
from kcr_ml.api.routes import brief, health, letters, prioritize
from kcr_ml.api.ws import chat as chat_ws
from kcr_ml.application.session_registry import SessionRegistry
from kcr_ml.config import Settings
from kcr_ml.exceptions import (
    AccessDeniedError,
    AppError,
    AuthenticationRequiredError,
    ResourceNotFoundError,
    ValidationFailedError,
)
from kcr_ml.infrastructure.data.backend_api import create_backend_http_client
from kcr_ml.infrastructure.llm.factory import create_llm

logger = logging.getLogger(__name__)

# Starlette HTTPException (unknown route 404, wrong method 405, ...) mapped onto the §7
# error contract; the codes are reused from the closed set in exceptions.py — the contract
# section does not introduce new codes (п. 63 §10 ARCHITECTURE-FULL.md).
_HTTP_STATUS_TO_CONTRACT: dict[int, tuple[type[AppError], str]] = {
    400: (ValidationFailedError, "Request validation failed"),
    401: (AuthenticationRequiredError, "User authorization required"),
    403: (AccessDeniedError, "Access denied"),
    404: (ResourceNotFoundError, "Route not found"),
    405: (ValidationFailedError, "Method not allowed for this route"),
}


def create_app(settings: Settings | None = None) -> FastAPI:
    """Build the FastAPI application; settings injectable for tests."""
    app_settings = settings or get_settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        app.state.llm = create_llm(app_settings)
        # one process-wide httpx client for every kcr-backend call (item 41)
        app.state.http_client = create_backend_http_client(app_settings.kcr_backend_base_url)
        try:
            yield
        finally:
            await app.state.http_client.aclose()
            await app.state.llm.aclose()

    app = FastAPI(title="kcr-ml", version="0.1.0", lifespan=lifespan)
    app.state.settings = app_settings
    # conversation-keyed chat sessions: in-memory, survives reconnects within the process
    app.state.chat_sessions = SessionRegistry(
        ttl_seconds=app_settings.ai_chat_session_ttl_minutes * 60,
        max_sessions=app_settings.ai_chat_max_sessions,
    )

    app.include_router(health.router)
    app.include_router(brief.router)
    app.include_router(prioritize.router)
    app.include_router(letters.router)
    app.include_router(chat_ws.router)

    @app.exception_handler(AppError)
    async def _app_error_handler(_request: Request, error: AppError) -> JSONResponse:
        return JSONResponse(status_code=error.http_status, content=error.to_body())

    @app.exception_handler(RequestValidationError)
    async def _validation_error_handler(_request: Request, error: RequestValidationError) -> JSONResponse:
        details = "; ".join(
            f"{'.'.join(str(part) for part in item['loc'])}: {item['msg']}" for item in error.errors()[:5]
        )
        body = ValidationFailedError(details or "Request validation failed").to_body()
        return JSONResponse(status_code=400, content=body)

    @app.exception_handler(StarletteHTTPException)
    async def _http_error_handler(_request: Request, error: StarletteHTTPException) -> JSONResponse:
        """Unknown route (404), wrong method (405) and app-raised HTTPException on the §7 contract."""
        error_class, message = _HTTP_STATUS_TO_CONTRACT.get(error.status_code, (AppError, "Internal server error"))
        return JSONResponse(
            status_code=error.status_code, content=error_class(message).to_body(), headers=error.headers
        )

    @app.exception_handler(Exception)
    async def _unexpected_error_handler(request: Request, error: Exception) -> JSONResponse:
        logger.exception("Unhandled error on %s %s", request.method, request.url.path)
        return JSONResponse(status_code=AppError.http_status, content=AppError("Internal server error").to_body())

    return app


app = create_app()

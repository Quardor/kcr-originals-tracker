"""Application settings (pydantic-settings, ARCHITECTURE.md §13).

All configuration comes from the environment (optionally ``.env``); the service
refuses to start on invalid or missing mandatory values (fail-fast, §9).
"""

from __future__ import annotations

from typing import Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

INTERNAL_TOKEN_MIN_BYTES = 32


class Settings(BaseSettings):
    """Strongly-typed settings; field names map 1:1 to environment variables."""

    model_config = SettingsConfigDict(env_file=".env", env_file_encoding="utf-8", extra="ignore", populate_by_name=True)

    # kcr-backend: this service answers to the backend alone
    kcr_backend_base_url: str
    auth_internal_token: str
    backend_concurrency: int = 4  # parallel bulk-snapshot requests against kcr-backend

    # LLM provider (OpenAI-compatible for both modes)
    llm_provider: Literal["api", "local"]
    llm_base_url: str
    llm_api_key: str | None = None
    llm_model: str
    llm_timeout_seconds: float = 60
    llm_max_tokens: int = 2048

    # AI behaviour limits
    ai_chat_history_limit: int = 20
    ai_max_tool_iterations: int = 5
    ai_max_table_rows: int = 50

    # Conversation-scoped chat sessions shared across WebSocket reconnects
    ai_chat_session_ttl_minutes: int = 120
    ai_chat_max_sessions: int = 200
    ai_chat_tool_history_chars: int = 3000

    # Business "today" timezone (item 54): containers run in UTC, so every
    # "today" computation must be anchored to this zone (kcr-backend uses the same).
    business_zone: str = "Europe/Moscow"

    # Letter template values this service injects into {{placeholders}} itself
    # (letters spec): a blank value only matters when a template actually uses it.
    doxi_url: str = ""
    instruction_url: str = Field(default="", validation_alias="DOCS_INSTRUCTION_URL")
    courier_address: str = ""
    post_address: str = ""

    @model_validator(mode="after")
    def _validate_mandatory_settings(self) -> Settings:
        if self.llm_provider == "api" and not (self.llm_api_key or "").strip():
            raise ValueError("LLM_API_KEY is required when LLM_PROVIDER=api")
        if self.ai_chat_history_limit < 1 or self.ai_max_tool_iterations < 1:
            raise ValueError("AI_CHAT_HISTORY_LIMIT and AI_MAX_TOOL_ITERATIONS must be >= 1")
        if self.ai_chat_session_ttl_minutes < 1 or self.ai_chat_max_sessions < 1 or self.ai_chat_tool_history_chars < 1:
            raise ValueError(
                "AI_CHAT_SESSION_TTL_MINUTES, AI_CHAT_MAX_SESSIONS and AI_CHAT_TOOL_HISTORY_CHARS must be >= 1"
            )
        if self.backend_concurrency < 1:
            raise ValueError("BACKEND_CONCURRENCY must be >= 1")
        if len(self.auth_internal_token.encode("utf-8")) < INTERNAL_TOKEN_MIN_BYTES:
            raise ValueError(f"AUTH_INTERNAL_TOKEN must be at least {INTERNAL_TOKEN_MIN_BYTES} bytes long")
        try:
            ZoneInfo(self.business_zone)
        except (ZoneInfoNotFoundError, ValueError) as error:
            raise ValueError(f"BUSINESS_ZONE is not a valid IANA time zone: '{self.business_zone}'") from error
        return self

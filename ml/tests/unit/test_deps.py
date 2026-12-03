"""Unit tests of API dependencies: the business-zone «today» (item 54)."""

from __future__ import annotations

from datetime import UTC, date, datetime, tzinfo

import pytest

from kcr_ml.api import deps
from kcr_ml.config import Settings
from tests.fakes import TEST_INTERNAL_TOKEN

# 23:30 UTC — a moment where the UTC date and the Europe/Moscow date differ:
# naive UTC «today» is 2026-11-08, in Moscow it is already 2026-11-09.
FROZEN_UTC_NOW = datetime(2026, 11, 8, 23, 30, tzinfo=UTC)


class _FrozenDateTime:
    """``datetime`` replacement frozen at FROZEN_UTC_NOW; honours the tz argument like datetime.now."""

    @classmethod
    def now(cls, tz: tzinfo | None = None) -> datetime:
        return FROZEN_UTC_NOW.astimezone(tz) if tz is not None else FROZEN_UTC_NOW.replace(tzinfo=None)


def make_settings(business_zone: str) -> Settings:
    return Settings(
        _env_file=None,
        kcr_backend_base_url="http://backend.test",
        auth_internal_token=TEST_INTERNAL_TOKEN,
        llm_provider="api",
        llm_base_url="http://llm.test/v1",
        llm_api_key="test-key",
        llm_model="test-model",
        business_zone=business_zone,
    )


def test_get_today_uses_business_zone(monkeypatch: pytest.MonkeyPatch) -> None:
    """The «today» handed to the chat is the configured zone's date, not the machine's."""
    monkeypatch.setattr(deps, "datetime", _FrozenDateTime)
    assert deps.get_today(make_settings("Europe/Moscow")) == date(2026, 11, 9)
    assert deps.get_today(make_settings("UTC")) == date(2026, 11, 8)


def test_settings_reject_invalid_business_zone() -> None:
    with pytest.raises(ValueError, match="BUSINESS_ZONE"):
        make_settings("Mars/Olympus")

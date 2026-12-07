"""Unit tests of Settings: the letter template values come from the environment."""

from __future__ import annotations

from typing import Any

from kcr_ml.config import Settings

BASE_KWARGS: dict[str, Any] = {
    "_env_file": None,
    "kcr_backend_base_url": "http://backend.test",
    "auth_internal_token": "test-internal-token-kcr-ml-0123456789abcdef",
    "llm_provider": "api",
    "llm_base_url": "http://llm.test/v1",
    "llm_api_key": "test-key",
    "llm_model": "test-model",
}


def test_settings_reads_letter_values_from_environment(monkeypatch: Any) -> None:
    monkeypatch.setenv("DOXI_URL", "https://doxi.example.com/pay")
    monkeypatch.setenv("DOCS_INSTRUCTION_URL", "https://docs.example.com/instruction")
    monkeypatch.setenv("COURIER_ADDRESS", "г. Москва, ул. Свободы, д. 89")
    monkeypatch.setenv("POST_ADDRESS", "117218, г. Москва, ул. Крепостная, д. 5")
    settings = Settings(**BASE_KWARGS)
    assert settings.doxi_url == "https://doxi.example.com/pay"
    assert settings.instruction_url == "https://docs.example.com/instruction"
    assert settings.courier_address == "г. Москва, ул. Свободы, д. 89"
    assert settings.post_address == "117218, г. Москва, ул. Крепостная, д. 5"


def test_settings_letter_values_default_blank_when_variables_absent(monkeypatch: Any) -> None:
    """Missing variables must not break startup or tests: blank defaults, no validation error."""
    for name in ("DOXI_URL", "DOCS_INSTRUCTION_URL", "COURIER_ADDRESS", "POST_ADDRESS"):
        monkeypatch.delenv(name, raising=False)
    settings = Settings(**BASE_KWARGS)
    assert settings.doxi_url == ""
    assert settings.instruction_url == ""
    assert settings.courier_address == ""
    assert settings.post_address == ""


def test_settings_letter_value_is_taken_as_is(monkeypatch: Any) -> None:
    """Blank/whitespace values are stored raw; whether that matters is the letter use-case's call."""
    monkeypatch.setenv("DOXI_URL", "   ")
    monkeypatch.delenv("DOCS_INSTRUCTION_URL", raising=False)
    settings = Settings(**BASE_KWARGS)
    assert settings.doxi_url == "   "
    assert settings.instruction_url == ""


def test_settings_letter_values_can_be_set_by_field_name() -> None:
    """Existing constructor callers keep working; instruction_url keeps its DOCS_INSTRUCTION_URL alias."""
    settings = Settings(**{**BASE_KWARGS, "instruction_url": "https://docs.example.com/by-name"})
    assert settings.instruction_url == "https://docs.example.com/by-name"

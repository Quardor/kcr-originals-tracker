"""Unit tests of the prioritize use-case (UC-3): free text → formal criteria."""

from __future__ import annotations

import json

import pytest

from kcr_ml.application.prioritize_service import prioritize
from kcr_ml.domain.criteria import ClientCriteria
from kcr_ml.exceptions import LlmInvalidResponseError
from tests.fakes import TODAY, FakeDataSource, ScriptedLlm, text_script

PROMPT = "Не VIP, непередано больше 25%, не в работе"

CRITERIA_JSON = json.dumps(
    {
        "exclude_client_types": ["VIP"],
        "min_untransferred_percent": 25,
        "in_work": False,
    }
)


@pytest.fixture
def source() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


async def test_prioritize_full_flow(source: FakeDataSource) -> None:
    """Only criteria extraction: the directory is never scanned, one LLM call, no ranking."""
    llm = ScriptedLlm([text_script(CRITERIA_JSON)])
    criteria = await prioritize(llm, PROMPT)
    assert isinstance(criteria, ClientCriteria)
    assert criteria.exclude_client_types == ["VIP"]
    assert criteria.min_untransferred_percent == 25
    assert criteria.in_work is False
    assert source.calls == []
    assert len(llm.calls) == 1


async def test_criteria_retry_on_invalid_then_valid(source: FakeDataSource) -> None:
    llm = ScriptedLlm(
        [
            text_script("Вот ваши критерии: ..."),  # not JSON
            text_script(CRITERIA_JSON),
        ]
    )
    criteria = await prioritize(llm, PROMPT)
    assert criteria.exclude_client_types == ["VIP"]
    assert criteria.min_untransferred_percent == 25
    assert criteria.in_work is False
    assert len(llm.calls) == 2  # criteria (x2), no other calls


async def test_criteria_code_fence_is_stripped(source: FakeDataSource) -> None:
    fenced = f"```json\n{CRITERIA_JSON}\n```"
    llm = ScriptedLlm([text_script(fenced)])
    criteria = await prioritize(llm, PROMPT)
    assert criteria.in_work is False


async def test_two_invalid_criteria_attempts_refuse(source: FakeDataSource) -> None:
    llm = ScriptedLlm([text_script("nope"), text_script("still not json")])
    with pytest.raises(LlmInvalidResponseError):
        await prioritize(llm, PROMPT)
    assert len(llm.calls) == 2


async def test_unknown_enum_in_criteria_is_invalid(source: FakeDataSource) -> None:
    bad = json.dumps({"dynamics_categories": ["STALE"]})
    llm = ScriptedLlm([text_script(bad), text_script(bad)])
    with pytest.raises(LlmInvalidResponseError):
        await prioritize(llm, PROMPT)


async def test_same_type_included_and_excluded_is_invalid(source: FakeDataSource) -> None:
    contradictory = json.dumps({"client_types": ["VIP"], "exclude_client_types": ["VIP"]})
    llm = ScriptedLlm([text_script(contradictory), text_script(contradictory)])
    with pytest.raises(LlmInvalidResponseError):
        await prioritize(llm, PROMPT)
    assert len(llm.calls) == 2

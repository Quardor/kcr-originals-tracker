"""Unit tests of the letter draft use-case (UC-6): confirmed data, explicit gaps."""

from __future__ import annotations

import pytest

from kcr_ml.application.letter_service import build_draft
from kcr_ml.domain.letter_templates import MISSING_PREFIX, TEMPLATES, VARIABLES, find_template, template_variable_keys
from kcr_ml.exceptions import ResourceNotFoundError
from tests.fakes import TODAY, FakeDataSource


@pytest.fixture
def source() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


def test_catalog_templates_use_only_agreed_variables() -> None:
    assert {template.id for template in TEMPLATES} >= {"debt_reminder", "call_followup", "claim_notice"}
    for template in TEMPLATES:
        used = template_variable_keys(template)
        assert used, f"template {template.id} has no variables"
        assert set(used) <= set(VARIABLES), f"template {template.id} uses unknown variables"
        assert {variable.key for variable in template.variables} == set(used)


async def test_draft_fills_confirmed_data_and_marks_missing(source: FakeDataSource) -> None:
    draft = await build_draft(source, client_id=2, template_id="debt_reminder")
    assert draft.subject == "Напоминание о передаче оригиналов документов (kcr_0002)"
    assert "Бета-Групп" in draft.body
    assert "10 из 50 документов (20%)" in draft.body
    assert "3 кв. 2026" in draft.body
    assert "06.11.2026" in draft.body
    # contact person is absent in the card: an explicit marker, not an invented value
    assert f"{MISSING_PREFIX}Контактное лицо]" in draft.body
    assert draft.missing_variables == ("Контактное лицо",)


async def test_draft_uses_selected_call_event(source: FakeDataSource) -> None:
    draft = await build_draft(source, client_id=2, template_id="call_followup", event_id=1)
    assert draft.event_id == 1
    assert draft.subject == "Итоги разговора (kcr_0002)"
    assert "дозвонились" in draft.body
    assert "Передаст оригиналы до 20 ноября" in draft.body
    assert "20.11.2026" in draft.body
    assert draft.missing_variables == ("Контактное лицо",)


async def test_claim_draft_uses_latest_claim(source: FakeDataSource) -> None:
    draft = await build_draft(source, client_id=2, template_id="claim_notice")
    assert "П-101" in draft.body
    assert "01.10.2026" in draft.body
    assert "отправлена" in draft.body


async def test_missing_snapshot_is_marked_not_invented(source: FakeDataSource) -> None:
    draft = await build_draft(source, client_id=9, template_id="debt_reminder")
    assert "Непередано документов" in draft.missing_variables
    assert "Всего документов" in draft.missing_variables
    assert "Отчётный период" in draft.missing_variables


async def test_unknown_template_and_client_raise_404(source: FakeDataSource) -> None:
    with pytest.raises(ResourceNotFoundError):
        await build_draft(source, client_id=2, template_id="unknown_template")
    with pytest.raises(ResourceNotFoundError):
        await build_draft(source, client_id=999, template_id="debt_reminder")


def test_find_template_returns_none_for_unknown_id() -> None:
    assert find_template("debt_reminder") is not None
    assert find_template("nope") is None

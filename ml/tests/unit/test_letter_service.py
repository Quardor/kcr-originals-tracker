"""Unit tests of UC-6 draft building from confirmed data only."""

from __future__ import annotations

import pytest

from kcr_ml.application.letter_service import build_draft
from kcr_ml.domain.letter_templates import find_template, render
from kcr_ml.exceptions import ResourceNotFoundError
from tests.fakes import TODAY, FakeDataSource


@pytest.fixture
def source() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


async def test_debt_reminder_uses_latest_snapshot(source: FakeDataSource) -> None:
    draft = await build_draft(source, 2, "debt_reminder")

    assert draft.template_id == "debt_reminder"
    assert draft.event_id is None
    assert "Бета-Групп" in draft.body
    assert "10" in draft.body
    assert "15.10.2026" in draft.body
    assert "3 кв. 2026" in draft.body
    assert "Вернулся после погашения" in draft.body
    assert "Контактное лицо" in draft.missing


async def test_call_followup_auto_picks_latest_call(source: FakeDataSource) -> None:
    draft = await build_draft(source, 2, "call_followup")

    assert draft.event_id == 1
    assert "Передаст оригиналы до 20 ноября" in draft.body
    assert "20.11.2026" in draft.body
    assert "связались" in draft.body


async def test_call_followup_respects_explicit_event(source: FakeDataSource) -> None:
    draft = await build_draft(source, 2, "call_followup", event_id=1)

    assert draft.event_id == 1


async def test_call_followup_without_calls_marks_call_values(source: FakeDataSource) -> None:
    draft = await build_draft(source, 9, "call_followup")

    assert draft.event_id is None
    assert "[НЕ ЗАПОЛНЕНО: Дата звонка]" in draft.body
    assert "Дата звонка" in draft.missing
    assert "Договорённость" in draft.missing


async def test_claim_notice_uses_first_claim(source: FakeDataSource) -> None:
    draft = await build_draft(source, 2, "claim_notice")

    assert "П-101" in draft.body
    assert "01.10.2026" in draft.body
    assert "отправлена" in draft.body


async def test_unknown_template_raises_not_found(source: FakeDataSource) -> None:
    with pytest.raises(ResourceNotFoundError):
        await build_draft(source, 2, "no_such_template")


async def test_unknown_client_raises_not_found(source: FakeDataSource) -> None:
    with pytest.raises(ResourceNotFoundError):
        await build_draft(source, 999, "debt_reminder")


async def test_unknown_event_raises_not_found(source: FakeDataSource) -> None:
    with pytest.raises(ResourceNotFoundError):
        await build_draft(source, 2, "call_followup", event_id=999)


async def test_client_without_snapshots_marks_snapshot_values(source: FakeDataSource) -> None:
    draft = await build_draft(source, 9, "debt_reminder")

    assert draft.event_id is None
    assert "Не передано документов" in draft.missing
    assert "[НЕ ЗАПОЛНЕНО: Не передано документов]" in draft.body


def test_render_replaces_confirmed_values_and_marks_the_rest() -> None:
    template = find_template("debt_reminder")
    assert template is not None

    subject, body, missing = render(
        template,
        {"organization": "ООО Тест", "not_transferred": "3"},
    )

    assert subject == "Напоминание о передаче оригиналов документов"
    assert "ООО Тест" in body
    assert "3" in body
    assert "[НЕ ЗАПОЛНЕНО: Организация]" not in body
    assert "[НЕ ЗАПОЛНЕНО: Не передано документов]" not in body
    assert "[НЕ ЗАПОЛНЕНО: Дата среза]" in body
    assert "Дата среза" in missing

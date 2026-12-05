"""Unit tests of the comment revision domain: normalization and compact rendering."""

from __future__ import annotations

from datetime import date

from kcr_ml.domain.revision import (
    MAX_SECTION_LENGTH,
    CommentSections,
    render_revision,
)

CREATED = date(2026, 11, 5)


def test_render_full_order_with_heading() -> None:
    sections = CommentSections(
        topic="Передача оригиналов",
        summary="Клиент подтвердил отправку.",
        client_position="Готов передать документы.",
        documents="Не переданы 10 оригиналов.",
        agreements="Передаст оригиналы до 20 ноября.",
        deadlines="До 20 ноября.",
        next_actions="Позвонить повторно.",
    )
    text = render_revision(sections, CREATED)
    assert text.splitlines() == [
        "Комментарий от 05.11.2026",
        "Тема: Передача оригиналов",
        "Содержание: Клиент подтвердил отправку.",
        "Позиция клиента: Готов передать документы.",
        "Документы: Не переданы 10 оригиналов.",
        "Договорённости: Передаст оригиналы до 20 ноября.",
        "Сроки: До 20 ноября.",
        "Следующие действия: Позвонить повторно.",
    ]


def test_render_omits_null_and_blank_sections() -> None:
    sections = CommentSections(topic="Звонок", summary=None, documents="   ", next_actions="Перезвонить")
    text = render_revision(sections)
    assert text.splitlines() == ["Тема: Звонок", "Следующие действия: Перезвонить"]


def test_render_heading_only_when_created_at_supplied() -> None:
    sections = CommentSections(summary="Клиент перезвонит.")
    assert render_revision(sections).splitlines() == ["Содержание: Клиент перезвонит."]
    with_date = render_revision(sections, CREATED)
    assert with_date.splitlines()[0] == "Комментарий от 05.11.2026"


def test_render_strips_values() -> None:
    sections = CommentSections(topic="  Звонок  ", summary="\n Клиент на связи. \t")
    assert render_revision(sections).splitlines() == ["Тема: Звонок", "Содержание: Клиент на связи."]


def test_normalized_blanks_become_none() -> None:
    sections = CommentSections(topic="  ", summary=" ok ", client_position=None)
    normalized = sections.normalized()
    assert normalized.topic is None
    assert normalized.summary == "ok"
    assert normalized.client_position is None
    assert normalized.has_content()
    assert not CommentSections().has_content()
    assert not CommentSections(topic="  ", summary="\n").normalized().has_content()


def test_oversized_section_detection() -> None:
    assert CommentSections(summary="x" * MAX_SECTION_LENGTH).oversized_section() is None
    assert CommentSections(summary="x" * (MAX_SECTION_LENGTH + 1)).oversized_section() == "summary"
    assert CommentSections(topic="ok", deadlines="d" * 2000).oversized_section() == "deadlines"

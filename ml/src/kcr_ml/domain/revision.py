"""UC-6 comment revision: section model and deterministic compact rendering.

Pure Python (ARCHITECTURE.md §3): the LLM returns structured sections, this
module normalizes and renders them into the final Russian comment text. The
``created_at`` date always comes from the backend metadata, never from the LLM
and never from the current date.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date

MAX_SECTION_LENGTH = 1000
MAX_REVISION_LENGTH = 4000

# Render order and Russian labels of the optional sections (ТЗ: compact template).
SECTION_LABELS: tuple[tuple[str, str], ...] = (
    ("topic", "Тема"),
    ("summary", "Содержание"),
    ("client_position", "Позиция клиента"),
    ("documents", "Документы"),
    ("agreements", "Договорённости"),
    ("deadlines", "Сроки"),
    ("next_actions", "Следующие действия"),
)


@dataclass(frozen=True, slots=True)
class CommentSections:
    """Structured revision of one operator comment; every section is optional."""

    topic: str | None = None
    summary: str | None = None
    client_position: str | None = None
    documents: str | None = None
    agreements: str | None = None
    deadlines: str | None = None
    next_actions: str | None = None

    def normalized(self) -> CommentSections:
        """Copy with values stripped; blank values become None."""
        values: dict[str, str | None] = {}
        for field_name, _label in SECTION_LABELS:
            value = getattr(self, field_name)
            if value is not None:
                value = value.strip() or None
            values[field_name] = value
        return CommentSections(**values)

    def has_content(self) -> bool:
        """At least one section carries text."""
        return any(getattr(self, field_name) for field_name, _label in SECTION_LABELS)

    def oversized_section(self, limit: int = MAX_SECTION_LENGTH) -> str | None:
        """Name of the first section over the limit, if any."""
        for field_name, _label in SECTION_LABELS:
            value = getattr(self, field_name)
            if value is not None and len(value) > limit:
                return field_name
        return None


def render_revision(sections: CommentSections, created_at: date | None = None) -> str:
    """Render compact Russian text; sections absent in the source are omitted.

    The heading ``Комментарий от DD.MM.YYYY`` is added only when the backend
    supplied ``created_at``; it is never inferred from the current date.
    """
    normalized = sections.normalized()
    lines: list[str] = []
    if created_at is not None:
        lines.append(f"Комментарий от {created_at.strftime('%d.%m.%Y')}")
    for field_name, label in SECTION_LABELS:
        value = getattr(normalized, field_name)
        if value:
            lines.append(f"{label}: {value}")
    return "\n".join(lines)

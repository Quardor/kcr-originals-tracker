"""Selection criteria of UC-3 (ARCHITECTURE.md §2).

The LLM structures a free-form request into ``ClientCriteria``; kcr-backend
applies them to the client directory as its worklist filter. Filtering and
ordering no longer happen in kcr-ml.
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(slots=True)
class ClientCriteria:
    """Structured selection criteria — the machine-readable part of a UC-3 answer.

    All fields are optional constraints combined with AND semantics; the field
    set mirrors the backend's WorklistFilterRequest.
    """

    client_types: list[str] | None = None
    exclude_client_types: list[str] | None = None
    min_untransferred_percent: float | None = None
    max_untransferred_percent: float | None = None
    dynamics_categories: list[str] | None = None
    in_work: bool | None = None
    assigned: bool | None = None
    next_contact_overdue: bool | None = None
    has_debt: bool | None = None

    def normalized(self) -> ClientCriteria:
        """Copy with enum names upper-cased, whatever case the LLM used."""

        def upper(values: list[str] | None) -> list[str] | None:
            return [v.strip().upper() for v in values] if values else None

        return ClientCriteria(
            client_types=upper(self.client_types),
            exclude_client_types=upper(self.exclude_client_types),
            min_untransferred_percent=self.min_untransferred_percent,
            max_untransferred_percent=self.max_untransferred_percent,
            dynamics_categories=upper(self.dynamics_categories),
            in_work=self.in_work,
            assigned=self.assigned,
            next_contact_overdue=self.next_contact_overdue,
            has_debt=self.has_debt,
        )

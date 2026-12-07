"""Ports of the application layer (ARCHITECTURE.md §3, §10).

Use-cases depend on these Protocols only; adapters in ``infrastructure/``
implement them. The read-only invariant is enforced here: ``DataSourcePort``
exposes reading methods only — no mutation path exists on any layer.
"""

from __future__ import annotations

from collections.abc import AsyncIterator, Mapping, Sequence
from dataclasses import dataclass
from datetime import date
from typing import Protocol

from kcr_ml.domain.model import (
    ClaimListItemView,
    ClaimStatus,
    ClaimView,
    ClientQuery,
    ClientsOverview,
    ClientView,
    DebtFilterClientView,
    ItemsPage,
    Page,
    SnapshotView,
    TabularData,
    TakenInWorkClientView,
)

# --------------------------------------------------------------------------------------
# LLM port
# --------------------------------------------------------------------------------------


@dataclass(frozen=True, slots=True)
class ToolSpec:
    """Declarative description of one tool exposed to the LLM."""

    name: str
    description: str
    parameters: dict[str, object]  # JSON Schema of the arguments object


@dataclass(frozen=True, slots=True)
class TextDelta:
    """A chunk of generated text."""

    text: str


@dataclass(frozen=True, slots=True)
class ToolCall:
    """Model request to invoke a tool."""

    id: str
    name: str
    arguments: dict[str, object]


@dataclass(frozen=True, slots=True)
class StreamDone:
    """End of one completion: finish reason and (when reported) total tokens."""

    finish_reason: str
    total_tokens: int | None


LlmEvent = TextDelta | ToolCall | StreamDone

# OpenAI-style message dicts: {"role": "...", "content": ...}; tool results use
# role "tool" with "tool_call_id". This dict shape is the universal port contract.
LlmMessage = Mapping[str, object]


class LlmPort(Protocol):
    """Unified streaming + tool-calling contract for every use-case and provider."""

    def chat_stream(
        self,
        messages: Sequence[LlmMessage],
        tools: Sequence[ToolSpec] = (),
    ) -> AsyncIterator[LlmEvent]:
        """Stream one completion; tool calls arrive as ToolCall events."""
        ...


# --------------------------------------------------------------------------------------
# Data source port (read-only by design)
# --------------------------------------------------------------------------------------


class DataSourcePort(Protocol):
    """Read-only view of kcr-backend data, executed on behalf of the current user."""

    async def list_clients(self, query: ClientQuery) -> Page: ...
    async def get_client(self, client_id: int) -> ClientView | None: ...
    async def list_snapshots(self, client_id: int, reporting_period: str | None = None) -> list[SnapshotView]: ...
    async def load_clients_overview(self) -> ClientsOverview:
        """The whole client directory plus snapshot histories in one call (GET /api/v1/clients/overview).

        ``clients`` is the full directory visible to the acting user (the same
        visibility as ``list_clients``); ``snapshots_by_client`` maps clientId →
        history ordered by date, then id. This is the load-all path of
        analytics and report export — no cap, no pagination.
        """
        ...

    async def list_snapshots_bulk(
        self,
        client_ids: Sequence[int],
        date_from: date | None = None,
        date_to: date | None = None,
    ) -> Mapping[int, list[SnapshotView]]:
        """Snapshot histories of many clients in bulk (GET /api/v1/snapshots).

        Returns a mapping clientId → snapshots (ordered by date, then id);
        clients without snapshots in range are absent from the mapping.
        """
        ...

    async def list_events(self, client_id: int, page: int = 0, size: int = 20) -> Page: ...
    async def list_claims(self, client_id: int) -> list[ClaimView]: ...
    async def today_worklist(self, page: int = 0, size: int = 20) -> Page: ...

    async def list_taken_in_work(
        self, date_from: date, date_to: date, limit: int = 200
    ) -> ItemsPage[TakenInWorkClientView]:
        """Clients taken in work within the inclusive ISO date range (GET /api/v1/clients/taken-in-work)."""
        ...

    async def list_claims_by_statuses(
        self, statuses: Sequence[ClaimStatus] | None = None, limit: int = 200
    ) -> ItemsPage[ClaimListItemView]:
        """Directory-wide claims by optional statuses (GET /api/v1/claims); absent statuses mean all."""
        ...

    async def search_clients_by_debt_filters(
        self, min_untransferred_percent: float, had_untransferred_documents: bool = True
    ) -> list[DebtFilterClientView]:
        """Worklist preview by debt criteria (POST /api/v1/worklist/preview — a read-only query)."""
        ...


# --------------------------------------------------------------------------------------
# Excel export port
# --------------------------------------------------------------------------------------


class ExcelExporterPort(Protocol):
    """Render one or more tables into an xlsx workbook."""

    def export(self, tables: Sequence[TabularData]) -> bytes: ...

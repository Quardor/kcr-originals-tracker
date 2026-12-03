"""Ports of the application layer (ARCHITECTURE.md §3, §10).

Use-cases depend on these Protocols only; adapters in ``infrastructure/``
implement them. The read-only invariant is enforced here: ``DataSourcePort``
exposes reading methods only — no mutation path exists on any layer.
"""

from __future__ import annotations

from collections.abc import AsyncIterator, Mapping, Sequence
from dataclasses import dataclass, replace
from datetime import date
from typing import Protocol

from kcr_ml.domain.model import (
    ClaimView,
    ClientQuery,
    ClientView,
    Page,
    SnapshotView,
    TabularData,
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


@dataclass(frozen=True, slots=True)
class ClientScan:
    """A bounded pass over the client directory plus the honest truncation flag."""

    clients: list[ClientView]
    truncated: bool


async def scan_clients(
    source: DataSourcePort,
    query: ClientQuery | None = None,
    max_clients: int = 500,
) -> ClientScan:
    """Page through the client directory (bounded by ``max_clients``), honestly.

    One client more than the cap is requested, so ``truncated`` is true exactly
    when the directory holds more clients than the cap (item 41).
    """
    base = query or ClientQuery(size=100)
    collected: list[ClientView] = []
    current = replace(base, page=0, size=100)
    truncated = False
    while True:
        result = await source.list_clients(current)
        collected.extend(item for item in result.content if isinstance(item, ClientView))
        if len(collected) > max_clients:
            truncated = True
            break
        if current.page + 1 >= result.total_pages:
            break
        current = current.next_page()
    return ClientScan(clients=collected[:max_clients], truncated=truncated)


async def iter_all_clients(
    source: DataSourcePort,
    query: ClientQuery | None = None,
    max_clients: int = 500,
) -> list[ClientView]:
    """Page through the whole client directory (bounded by ``max_clients``)."""
    return (await scan_clients(source, query, max_clients)).clients


# --------------------------------------------------------------------------------------
# Excel export port
# --------------------------------------------------------------------------------------


class ExcelExporterPort(Protocol):
    """Render one or more tables into an xlsx workbook."""

    def export(self, tables: Sequence[TabularData]) -> bytes: ...

"""UC-1: chat use-case — in-memory history, tool-calling loop, streaming events.

Tools are reading methods of ``DataSourcePort`` described declaratively; results
are returned to the LLM verbatim (as JSON) and, when tabular, additionally sent
to the client as a ``data`` message. Domain enums are worded with the Russian
labels of ``domain.labels``, so answers use the same wording as the main UI.
The LLM never gets HTTP, SQL or mutation paths — the read-only invariant holds here too.
"""

from __future__ import annotations

import json
import uuid
from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import dataclass
from datetime import date
from typing import Any

from pydantic import BaseModel, Field, ValidationError, model_validator

from kcr_ml.application.brief_service import collect_brief_bundle
from kcr_ml.application.ports import (
    DataSourcePort,
    LlmMessage,
    LlmPort,
    StreamDone,
    TextDelta,
    ToolCall,
    ToolSpec,
)
from kcr_ml.domain.labels import (
    call_result_label,
    claim_status_label,
    client_event_type_label,
    client_type_label,
    client_types_label,
    sanction_status_label,
    stage_label,
)
from kcr_ml.domain.model import (
    ClaimListItemView,
    ClaimStatus,
    ClientQuery,
    ClientType,
    ClientView,
    EventView,
    Page,
    SnapshotView,
    TabularData,
    TakenInWorkClientView,
    WorkStage,
)
from kcr_ml.domain.prompts import CHAT_SYSTEM_PROMPT
from kcr_ml.exceptions import ResourceNotFoundError, ToolLoopLimitExceededError

# --------------------------------------------------------------------------------------
# Outgoing chat events (the WS layer serializes them, §7)
# --------------------------------------------------------------------------------------


@dataclass(frozen=True, slots=True)
class DeltaEvent:
    content: str


@dataclass(frozen=True, slots=True)
class ToolStatusEvent:
    tool: str


@dataclass(frozen=True, slots=True)
class DataEvent:
    table: TabularData


@dataclass(frozen=True, slots=True)
class DoneEvent:
    message_id: str
    total_tokens: int | None


ChatEvent = DeltaEvent | ToolStatusEvent | DataEvent | DoneEvent

# Marker appended to tool payloads that were cut for the stored history
TOOL_CONTENT_CUT_MARKER = "…[обрезано]"

# --------------------------------------------------------------------------------------
# Tools — thin wrappers over DataSourcePort
# --------------------------------------------------------------------------------------


@dataclass(frozen=True, slots=True)
class ToolResult:
    """Tool outcome: text content for the LLM and an optional table for the user."""

    content: str
    data: TabularData | None = None


class SearchClientsArgs(BaseModel):
    search: str | None = None
    client_types: list[str] | None = None
    stage: str | None = None
    unassigned: bool | None = None
    page: int = Field(default=0, ge=0, le=1000)
    size: int = Field(default=20, ge=1, le=100)


class ClientIdArgs(BaseModel):
    client_id: int


class EventsArgs(BaseModel):
    client_id: int
    limit: int = Field(default=20, ge=1, le=100)


class TakenInWorkArgs(BaseModel):
    from_date: date
    to_date: date

    @model_validator(mode="after")
    def _range_is_ordered(self) -> TakenInWorkArgs:
        if self.from_date > self.to_date:
            raise ValueError("from_date must not be after to_date")
        return self


class OpenClaimsArgs(BaseModel):
    statuses: list[str] | None = None


class UntransferredDocsArgs(BaseModel):
    min_percent: float = Field(ge=0.0, le=100.0)


def _clients_table(clients: list[ClientView]) -> TabularData:
    from kcr_ml.domain.model import Column

    rows = [
        (
            client.kcr_code,
            client.organization_name,
            client_types_label(client.client_types) or None,
            stage_label(client.stage),
            client.assignee_display_name,
            client.next_contact_at.isoformat() if client.next_contact_at else None,
        )
        for client in clients
    ]
    return TabularData(
        title="Клиенты",
        columns=(
            Column("kcr_code", "Код KCR"),
            Column("organization_name", "Организация"),
            Column("client_types", "Типы"),
            Column("stage", "Этап"),
            Column("assignee", "Ответственный"),
            Column("next_contact_at", "След. контакт"),
        ),
        rows=tuple(rows),
    )


def _clients_content(clients: list[ClientView], total: int) -> str:
    payload = {
        "total": total,
        "clients": [
            {
                "id": client.id,
                "kcr_code": client.kcr_code,
                "organization_name": client.organization_name,
                "client_types": [client_type_label(item) for item in client.client_types],
                "stage": stage_label(client.stage),
                "assignee": client.assignee_display_name,
                "next_contact_at": client.next_contact_at.isoformat() if client.next_contact_at else None,
            }
            for client in clients
        ],
    }
    return json.dumps(payload, ensure_ascii=False)


async def _tool_search_clients(source: DataSourcePort, args: SearchClientsArgs) -> ToolResult:
    query = ClientQuery(
        search=args.search,
        client_types=tuple(ClientType(value) for value in args.client_types or ()),
        stage=WorkStage(args.stage) if args.stage else None,
        unassigned=args.unassigned,
        page=args.page,
        size=args.size,
    )
    result: Page = await source.list_clients(query)
    clients = [item for item in result.content if isinstance(item, ClientView)]
    return ToolResult(_clients_content(clients, result.total_elements), _clients_table(clients))


async def _tool_get_client(source: DataSourcePort, args: ClientIdArgs) -> ToolResult:
    client = await source.get_client(args.client_id)
    if client is None:
        return ToolResult(json.dumps({"error": f"client {args.client_id} not found"}, ensure_ascii=False))
    payload = {
        "id": client.id,
        "kcr_code": client.kcr_code,
        "organization_name": client.organization_name,
        "inn": client.inn,
        "client_types": [client_type_label(item) for item in client.client_types],
        "stage": stage_label(client.stage),
        "assignee": client.assignee_display_name,
        "next_contact_at": client.next_contact_at.isoformat() if client.next_contact_at else None,
        "contact_person": client.contact_person,
        "contact_phone": client.contact_phone,
        "contact_email": client.contact_email,
        "manager": client.manager,
        "created_at": client.created_at.date().isoformat() if client.created_at else None,
    }
    return ToolResult(json.dumps(payload, ensure_ascii=False))


async def _tool_get_client_snapshots(source: DataSourcePort, args: ClientIdArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    snapshots: list[SnapshotView] = await source.list_snapshots(args.client_id)
    rows = [
        (
            snapshot.reporting_period,
            snapshot.snapshot_date.isoformat(),
            snapshot.total_documents,
            snapshot.not_transferred_documents,
            snapshot.untransferred_percent,
        )
        for snapshot in snapshots
    ]
    table = TabularData(
        title="Срезы передачи документов",
        columns=(
            Column("reporting_period", "Период"),
            Column("snapshot_date", "Дата среза"),
            Column("total_documents", "Всего документов"),
            Column("not_transferred_documents", "Непередано"),
            Column("percent", "% непередано"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps(table.as_dicts(), ensure_ascii=False), table)


async def _tool_get_client_events(source: DataSourcePort, args: EventsArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    page: Page = await source.list_events(args.client_id, page=0, size=args.limit)
    events = [item for item in page.content if isinstance(item, EventView)]
    rows = [
        (
            event.created_at.date().isoformat(),
            client_event_type_label(event.type),
            event.author_username,
            call_result_label(event.call_result) if event.call_result else None,
            event.agreement,
            event.comment,
        )
        for event in events
    ]
    table = TabularData(
        title="События клиента",
        columns=(
            Column("date", "Дата"),
            Column("type", "Тип"),
            Column("author", "Автор"),
            Column("call_result", "Результат звонка"),
            Column("agreement", "Договорённость"),
            Column("comment", "Комментарий"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps({"total": page.total_elements, "events": table.as_dicts()}, ensure_ascii=False), table)


async def _tool_get_client_claims(source: DataSourcePort, args: ClientIdArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    claims = await source.list_claims(args.client_id)
    rows = [
        (
            claim.number,
            claim.claim_date.isoformat(),
            claim_status_label(claim.status),
            "; ".join(f"{s.name} ({sanction_status_label(s.status)})" for s in claim.sanctions) or None,
        )
        for claim in claims
    ]
    table = TabularData(
        title="Претензии",
        columns=(
            Column("number", "Номер"),
            Column("claim_date", "Дата"),
            Column("status", "Статус"),
            Column("sanctions", "Санкции"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps(table.as_dicts(), ensure_ascii=False), table)


async def _tool_get_today_clients(source: DataSourcePort, args: None) -> ToolResult:
    page: Page = await source.today_worklist(page=0, size=100)
    clients = [item for item in page.content if isinstance(item, ClientView)]
    return ToolResult(_clients_content(clients, page.total_elements), _clients_table(clients))


# Uncovered claims: the «незакрытые» default of find_open_claims (SATISFIED/CANCELLED are closed).
OPEN_CLAIM_STATUSES: tuple[ClaimStatus, ...] = (ClaimStatus.NEW, ClaimStatus.SENT, ClaimStatus.RECEIVED)


async def _tool_build_client_brief(source: DataSourcePort, args: ClientIdArgs) -> ToolResult:
    """The UC-2 facts block as is; the LLM is never invoked inside a tool."""
    try:
        bundle = await collect_brief_bundle(source, args.client_id)
    except ResourceNotFoundError:
        return ToolResult(json.dumps({"error": f"client {args.client_id} not found"}, ensure_ascii=False))
    return ToolResult(json.dumps({"facts": bundle.facts}, ensure_ascii=False))


async def _tool_find_taken_in_work(source: DataSourcePort, args: TakenInWorkArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    result = await source.list_taken_in_work(args.from_date, args.to_date)
    clients = [item for item in result.items if isinstance(item, TakenInWorkClientView)]
    rows = [
        (
            item.kcr_code,
            item.client_name,
            item.inn,
            item.taken_at.date().isoformat(),
            item.taken_by,
            stage_label(item.stage) if item.stage else None,
            item.assignee_name,
            item.current_untransferred_percent,
            item.open_claims_count,
        )
        for item in clients
    ]
    table = TabularData(
        title=f"Клиенты, взятые в работу {args.from_date.isoformat()} — {args.to_date.isoformat()}",
        columns=(
            Column("kcr_code", "Код KCR"),
            Column("client_name", "Клиент"),
            Column("inn", "ИНН"),
            Column("taken_at", "Взят в работу"),
            Column("taken_by", "Кем взят"),
            Column("stage", "Этап"),
            Column("assignee", "Ответственный"),
            Column("percent", "% непередано"),
            Column("open_claims", "Открытых претензий"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps({"total": result.total, "clients": table.as_dicts()}, ensure_ascii=False), table)


async def _tool_find_open_claims(source: DataSourcePort, args: OpenClaimsArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    statuses = tuple(ClaimStatus(s) for s in args.statuses) if args.statuses else OPEN_CLAIM_STATUSES
    result = await source.list_claims_by_statuses(statuses)
    claims = [item for item in result.items if isinstance(item, ClaimListItemView)]
    rows = [
        (
            item.kcr_code,
            item.client_name,
            item.number,
            item.claim_date.isoformat(),
            claim_status_label(item.status),
            item.received_by_client_at.isoformat() if item.received_by_client_at else None,
        )
        for item in claims
    ]
    statuses_title = ", ".join(claim_status_label(status) for status in statuses)
    table = TabularData(
        title=f"Претензии ({statuses_title})",
        columns=(
            Column("kcr_code", "Код KCR"),
            Column("client_name", "Клиент"),
            Column("number", "Номер"),
            Column("claim_date", "Дата"),
            Column("status", "Статус"),
            Column("received_by_client_at", "Получена клиентом"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps({"total": result.total, "claims": table.as_dicts()}, ensure_ascii=False), table)


async def _tool_find_untransferred_documents(source: DataSourcePort, args: UntransferredDocsArgs) -> ToolResult:
    from kcr_ml.domain.model import Column

    clients = await source.search_clients_by_debt_filters(args.min_percent, True)
    rows = [
        (
            item.kcr_code,
            item.organization_name,
            item.inn,
            item.percent_not_transferred,
            stage_label(item.stage) if item.stage else None,
        )
        for item in clients
    ]
    table = TabularData(
        title=f"Были неотправленные документы, сейчас непередано больше {args.min_percent:g}%",
        columns=(
            Column("kcr_code", "Код KCR"),
            Column("organization_name", "Организация"),
            Column("inn", "ИНН"),
            Column("percent", "% непередано"),
            Column("stage", "Этап"),
        ),
        rows=tuple(rows),
    )
    return ToolResult(json.dumps({"total": len(clients), "clients": table.as_dicts()}, ensure_ascii=False), table)


@dataclass(frozen=True, slots=True)
class ChatTool:
    """One tool exposed to the LLM: spec, args model and DataSourcePort handler."""

    spec: ToolSpec
    args_model: type[BaseModel] | None
    handler: Callable[[DataSourcePort, Any], Awaitable[ToolResult]]


CHAT_TOOLS: tuple[ChatTool, ...] = (
    ChatTool(
        spec=ToolSpec(
            name="search_clients",
            description=(
                "Поиск клиентов по фильтрам: подстрока в коде KCR или ИНН, типы клиента "
                "(любой из перечисленных; NEWCOMER ловит и автоматических новичков), этап, "
                "без ответственного."
            ),
            parameters={
                "type": "object",
                "properties": {
                    "search": {"type": "string", "description": "подстрока в коде KCR или ИНН"},
                    "client_types": {
                        "type": "array",
                        "items": {"type": "string", "enum": [t.value for t in ClientType]},
                        "description": "типы клиента: подойдут клиенты с любым из них",
                    },
                    "stage": {"type": "string", "enum": [s.value for s in WorkStage]},
                    "unassigned": {"type": "boolean"},
                    "page": {"type": "integer", "minimum": 0},
                    "size": {"type": "integer", "minimum": 1, "maximum": 100},
                },
            },
        ),
        args_model=SearchClientsArgs,
        handler=_tool_search_clients,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="get_client",
            description="Карточка клиента по внутреннему id: контакты, тип, этап, ответственный.",
            parameters={
                "type": "object",
                "properties": {"client_id": {"type": "integer"}},
                "required": ["client_id"],
            },
        ),
        args_model=ClientIdArgs,
        handler=_tool_get_client,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="get_client_snapshots",
            description="История срезов передачи документов клиента (период, всего, непередано, %).",
            parameters={
                "type": "object",
                "properties": {"client_id": {"type": "integer"}},
                "required": ["client_id"],
            },
        ),
        args_model=ClientIdArgs,
        handler=_tool_get_client_snapshots,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="get_client_events",
            description="События клиента от новых к старым: звонки (результат, договорённость), письма, комментарии.",
            parameters={
                "type": "object",
                "properties": {
                    "client_id": {"type": "integer"},
                    "limit": {"type": "integer", "minimum": 1, "maximum": 100},
                },
                "required": ["client_id"],
            },
        ),
        args_model=EventsArgs,
        handler=_tool_get_client_events,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="get_client_claims",
            description="Претензии клиента и наложенные санкции.",
            parameters={
                "type": "object",
                "properties": {"client_id": {"type": "integer"}},
                "required": ["client_id"],
            },
        ),
        args_model=ClientIdArgs,
        handler=_tool_get_client_claims,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="get_today_clients",
            description=("Клиенты, которым сегодня требуется внимание: контакт просрочен или назначен на сегодня."),
            parameters={"type": "object", "properties": {}},
        ),
        args_model=None,
        handler=_tool_get_today_clients,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="build_client_brief",
            description=(
                "Краткая история клиента перед звонком: состояние передачи документов, динамика, "
                "последние контакты и договорённости, претензии."
            ),
            parameters={
                "type": "object",
                "properties": {"client_id": {"type": "integer"}},
                "required": ["client_id"],
            },
        ),
        args_model=ClientIdArgs,
        handler=_tool_build_client_brief,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="find_taken_in_work",
            description=(
                "Клиенты, взятые в работу за период (даты включительно): кто и когда взял, этап, "
                "текущая доля непереданных документов, открытые претензии."
            ),
            parameters={
                "type": "object",
                "properties": {
                    "from_date": {"type": "string", "description": "начало периода, ISO ГГГГ-ММ-ДД"},
                    "to_date": {"type": "string", "description": "конец периода, ISO ГГГГ-ММ-ДД"},
                },
                "required": ["from_date", "to_date"],
            },
        ),
        args_model=TakenInWorkArgs,
        handler=_tool_find_taken_in_work,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="find_open_claims",
            description=(
                "Претензии по всем клиентам: по умолчанию незакрытые — NEW, SENT, RECEIVED; "
                "SATISFIED и CANCELLED — закрытые, в выборку по умолчанию не попадают."
            ),
            parameters={
                "type": "object",
                "properties": {
                    "statuses": {
                        "type": "array",
                        "items": {"type": "string", "enum": [s.value for s in ClaimStatus]},
                    },
                },
            },
        ),
        args_model=OpenClaimsArgs,
        handler=_tool_find_open_claims,  # type: ignore[arg-type]
    ),
    ChatTool(
        spec=ToolSpec(
            name="find_untransferred_documents",
            description=(
                "Клиенты, у которых были неотправленные документы и сейчас доля непереданных "
                "больше указанной, в процентах (0–100). По семантике списка обзвона новички "
                "в зоне риска (NEWCOMER_RISK) при фильтре по минимуму процентов не учитываются."
            ),
            parameters={
                "type": "object",
                "properties": {
                    "min_percent": {"type": "number", "minimum": 0, "maximum": 100},
                },
                "required": ["min_percent"],
            },
        ),
        args_model=UntransferredDocsArgs,
        handler=_tool_find_untransferred_documents,  # type: ignore[arg-type]
    ),
)

_TOOLS_BY_NAME = {tool.spec.name: tool for tool in CHAT_TOOLS}


class ChatSession:
    """Bounded history + tool-calling loop; serves one connection or one registry conversation."""

    def __init__(
        self,
        source: DataSourcePort,
        llm: LlmPort,
        *,
        today: date,
        history_limit: int,
        max_tool_iterations: int,
        max_table_rows: int,
        tool_history_chars: int = 3000,
    ) -> None:
        self._source = source
        self._llm = llm
        self._today = today
        self._history_limit = history_limit
        self._max_tool_iterations = max_tool_iterations
        self._max_table_rows = max_table_rows
        self._tool_history_chars = tool_history_chars
        # History is stored in whole turns; the LLM gets the flattened messages.
        self._turns: list[list[LlmMessage]] = []

    def attach(self, source: DataSourcePort) -> None:
        """Rebind the per-connection data source (registry sessions outlive connections)."""
        self._source = source

    async def handle(self, user_text: str) -> AsyncIterator[ChatEvent]:
        """Process one user message; stream deltas, tool statuses, data and done."""
        system = {"role": "system", "content": f"{CHAT_SYSTEM_PROMPT}\n\nСегодня: {self._today.isoformat()}."}
        history = [message for turn in self._turns for message in turn]
        working: list[LlmMessage] = [
            system,
            *history,
            {"role": "user", "content": user_text},
        ]
        turn_start = len(working) - 1  # the user message opens the turn
        tools = tuple(tool.spec for tool in CHAT_TOOLS)

        for _iteration in range(self._max_tool_iterations + 1):
            turn_text: list[str] = []
            tool_calls: list[ToolCall] = []
            total_tokens: int | None = None
            async for event in self._llm.chat_stream(working, tools):
                if isinstance(event, TextDelta):
                    turn_text.append(event.text)
                    yield DeltaEvent(event.text)
                elif isinstance(event, ToolCall):
                    tool_calls.append(event)
                elif isinstance(event, StreamDone):
                    total_tokens = event.total_tokens

            if not tool_calls:
                self._remember(working[turn_start:], "".join(turn_text))
                yield DoneEvent(uuid.uuid4().hex[:12], total_tokens)
                return

            if _iteration == self._max_tool_iterations:
                raise ToolLoopLimitExceededError(
                    f"Tool loop exceeded {self._max_tool_iterations} iterations without a final answer"
                )

            working.append(self._assistant_tool_calls_message(tool_calls, "".join(turn_text)))
            for call in tool_calls:
                yield ToolStatusEvent(call.name)
                result = await self._execute(call)
                working.append({"role": "tool", "tool_call_id": call.id, "content": result.content})
                if result.data is not None:
                    yield DataEvent(result.data.limited(self._max_table_rows))

    def _remember(self, turn: list[LlmMessage], assistant_text: str) -> None:
        """Store the whole turn: user + intermediate assistant(tool_calls) + tool + final assistant."""
        stored = [self._for_history(message) for message in turn]
        stored.append({"role": "assistant", "content": assistant_text})
        self._turns.append(stored)
        self._trim_history()

    def _for_history(self, message: LlmMessage) -> LlmMessage:
        """Bound tool payloads: their full size matters only within the current turn."""
        if message.get("role") == "tool":
            content = str(message.get("content", ""))
            if len(content) > self._tool_history_chars:
                return {**message, "content": content[: self._tool_history_chars] + TOOL_CONTENT_CUT_MARKER}
        return message

    def _trim_history(self) -> None:
        """Drop whole oldest turns while the flattened history exceeds the limit.

        Turns are self-contained (user → assistant(tool_calls) → tool… → final
        assistant), so the head of the kept history never starts with an orphan
        tool message or an assistant whose tool calls lack their answers — the
        OpenAI-compatible API would reject such a sequence. A single turn bigger
        than the limit is kept whole rather than split.
        """
        while len(self._turns) > 1 and sum(len(turn) for turn in self._turns) > self._history_limit:
            self._turns.pop(0)

    async def _execute(self, call: ToolCall) -> ToolResult:
        """Run one tool call; invalid arguments become a recoverable error payload."""
        tool = _TOOLS_BY_NAME.get(call.name)
        if tool is None:
            return ToolResult(json.dumps({"error": f"unknown tool '{call.name}'"}, ensure_ascii=False))
        try:
            if tool.args_model is None:
                handler = tool.handler
                return await handler(self._source, None)
            parsed = tool.args_model.model_validate(call.arguments)
            return await tool.handler(self._source, parsed)
        except ValidationError as error:
            return ToolResult(
                json.dumps({"error": f"invalid arguments: {error.error_count()} errors"}, ensure_ascii=False)
            )
        except ValueError as error:
            # unexpected enum value from the model (item 55d): report to the LLM, keep iterating
            return ToolResult(json.dumps({"error": str(error)}, ensure_ascii=False))

    @staticmethod
    def _assistant_tool_calls_message(calls: list[ToolCall], text: str) -> LlmMessage:
        return {
            "role": "assistant",
            "content": text or None,
            "tool_calls": [
                {
                    "id": call.id,
                    "type": "function",
                    "function": {
                        "name": call.name,
                        "arguments": json.dumps(call.arguments, ensure_ascii=False, default=str),
                    },
                }
                for call in calls
            ],
        }

"""Test doubles: in-memory DataSourcePort, scripted LlmPort, seed universe, backend header helper."""

from __future__ import annotations

from collections.abc import Sequence
from datetime import UTC, date, datetime, time, timedelta
from typing import Any

from kcr_ml.application.ports import LlmEvent, LlmMessage, StreamDone, TextDelta, ToolSpec
from kcr_ml.domain.model import (
    CallResult,
    ClaimListItemView,
    ClaimStatus,
    ClaimView,
    ClientEventType,
    ClientQuery,
    ClientsOverview,
    ClientType,
    ClientView,
    DebtFilterClientView,
    DynamicsCategory,
    EventView,
    ItemsPage,
    Page,
    SanctionStatus,
    SanctionView,
    SnapshotView,
    TakenInWorkClientView,
    WorkStage,
)

TEST_INTERNAL_TOKEN = "test-internal-token-kcr-ml-0123456789abcdef"


def backend_headers(
    *, role: str = "ADMIN", user_id: int = 1, token: str = "access-token", internal_token: str = TEST_INTERNAL_TOKEN
) -> dict[str, str]:
    """Headers kcr-backend sends after it has authenticated the user."""
    return {
        "Authorization": f"Bearer {token}",
        "X-Internal-Token": internal_token,
        "X-Kcr-User-Id": str(user_id),
        "X-Kcr-User-Role": role,
    }


TODAY = date(2026, 11, 8)
LONG_AGO = datetime(2025, 6, 1, tzinfo=UTC)
P1, P2, P3 = "1 кв. 2026", "2 кв. 2026", "3 кв. 2026"
D1, D2, D3 = date(2026, 4, 15), date(2026, 7, 15), date(2026, 10, 15)
D3B = D3 + timedelta(days=7)


class ScriptedLlm:
    """LlmPort replaying scripted event sequences, one script per chat_stream call."""

    def __init__(self, scripts: Sequence[Sequence[LlmEvent]] | None = None) -> None:
        self.scripts: list[Sequence[LlmEvent]] = list(scripts or [])
        self.calls: list[dict[str, Any]] = []

    async def aclose(self) -> None:
        return None

    async def chat_stream(
        self,
        messages: Sequence[LlmMessage],
        tools: Sequence[ToolSpec] = (),
    ) -> Any:
        self.calls.append({"messages": [dict(m) for m in messages], "tools": [t.name for t in tools]})
        if not self.scripts:
            raise AssertionError("ScriptedLlm has no script left")
        script = self.scripts.pop(0)
        for event in script:
            yield event


def text_script(text: str, *, finish: str = "stop", tokens: int = 7) -> list[LlmEvent]:
    """A script that streams one plain-text answer."""
    return [TextDelta(text), StreamDone(finish_reason=finish, total_tokens=tokens)]


# --------------------------------------------------------------------------------------
# Seed universe
# --------------------------------------------------------------------------------------

OP1_ID, OP1 = 11, "op.morozova"
OP2_ID, OP2 = 12, "op.volkov"

OPEN_CLAIM_STATUSES = (ClaimStatus.NEW, ClaimStatus.SENT, ClaimStatus.RECEIVED)

# Deterministic «взяты в работу» moments of the seed universe: clients 2 and 8 — late July 2026.
TAKEN_AT_OVERRIDES = {
    2: datetime(2026, 7, 28, 10, 0, tzinfo=UTC),
    8: datetime(2026, 7, 31, 12, 30, tzinfo=UTC),
}


def default_taken_in_work(
    clients: list[ClientView], snapshots: list[SnapshotView], claims: list[ClaimView]
) -> list[TakenInWorkClientView]:
    """«Taken in work» rows for the seed universe, backend contract of GET /clients/taken-in-work."""
    rows: list[TakenInWorkClientView] = []
    for client in clients:
        if not client.in_work:
            continue
        history = sorted((s for s in snapshots if s.client_id == client.id), key=lambda s: (s.snapshot_date, s.id))
        latest = history[-1] if history else None
        open_claims = sum(1 for claim in claims if claim.client_id == client.id and claim.status in OPEN_CLAIM_STATUSES)
        rows.append(
            TakenInWorkClientView(
                client_id=client.id,
                kcr_code=client.kcr_code,
                client_name=client.organization_name,
                inn=client.inn,
                taken_at=TAKEN_AT_OVERRIDES.get(
                    client.id, datetime.combine(TODAY - timedelta(days=2), time(9, 0), tzinfo=UTC)
                ),
                taken_by=client.assignee_display_name or "admin",
                stage=client.stage,
                assignee_name=client.assignee_display_name,
                in_work=True,
                current_untransferred_percent=latest.untransferred_percent if latest else None,
                open_claims_count=open_claims,
            )
        )
    return rows


def default_directory_claims(clients: list[ClientView], claims: list[ClaimView]) -> list[ClaimListItemView]:
    """Flat directory-wide claims for the seed universe (GET /api/v1/claims contract)."""
    by_id = {client.id: client for client in clients}
    return [
        ClaimListItemView(
            claim_id=claim.id,
            client_id=claim.client_id,
            kcr_code=by_id[claim.client_id].kcr_code,
            client_name=by_id[claim.client_id].organization_name,
            number=claim.number,
            claim_date=claim.claim_date,
            incident_number=claim.incident_number,
            status=claim.status,
            received_by_client_at=claim.received_by_client_at,
        )
        for claim in claims
    ]


def _client(
    n: int,
    kcr: str,
    name: str,
    client_types: ClientType | tuple[ClientType, ...] | None = None,
    **kw: Any,
) -> ClientView:
    defaults: dict[str, Any] = {
        "inn": f"77000000{n:02d}",
        "organization_name": name,
        "client_types": (client_types,) if isinstance(client_types, ClientType) else tuple(client_types or ()),
        "stage": WorkStage.NOT_IN_WORK,
        "created_at": LONG_AGO,
    }
    defaults.update(kw)
    return ClientView(id=n, kcr_code=kcr, **defaults)


Universe = tuple[list[ClientView], list[SnapshotView], list[EventView], list[ClaimView]]


def synthetic_clients(count: int, *, id_start: int = 1) -> list[ClientView]:
    """Plain clients without snapshots — for large-directory tests (item 41)."""
    return [
        ClientView(
            id=id_start + index,
            kcr_code=f"kcr_{id_start + index:04d}",
            inn=f"7700{index:06d}",
            organization_name=f"Клиент-{id_start + index}",
        )
        for index in range(count)
    ]


def build_universe(today: date = TODAY) -> Universe:
    """Deterministic dataset covering every dynamics category and work stage.

    Categories are the ones kcr-backend saves on each snapshot (single source,
    item 42c); the current category of a client is that of its last snapshot:
      1 Альфа PERSISTENT(45%), 2 Бета REAPPEARED(20%), 3 Гамма NEWCOMER_RISK(2.5%),
      4 Дельта DECREASING(10%), 5 Эпсилон NO_DEBT, 6 Вектор FIRST_OCCURRENCE(30%),
      7 Заря FIRST_OCCURRENCE(10%), 8 Иртыш FIRST_OCCURRENCE(5%), 9 Кедр no data,
      10 Ладога UNCHANGED_OR_GROWING(25%).
    """
    clients = [
        _client(1, "kcr_0001", "Альфа-Сервис", ClientType.WORKS_VIA_MP),
        _client(
            2,
            "kcr_0002",
            "Бета-Групп",
            ClientType.VIP,
            stage=WorkStage.FIRST_CALL,
            assignee_id=OP1_ID,
            assignee_display_name="Морозова А. В.",
            next_contact_at=today - timedelta(days=2),
        ),
        _client(
            3,
            "kcr_0003",
            "Гамма-Трейд",
            ClientType.NEWCOMER,
            stage=WorkStage.IN_POOL,
            created_at=datetime.combine(today - timedelta(days=60), datetime.min.time(), tzinfo=UTC),
        ),
        _client(4, "kcr_0004", "Дельта-Плюс", ClientType.WORKS_VIA_MP, stage=WorkStage.IN_POOL),
        _client(
            5,
            "kcr_0005",
            "Эпсилон",
            None,
            stage=WorkStage.COMPLETED,
            assignee_id=OP2_ID,
            assignee_display_name="Волков Д. И.",
            next_contact_at=today + timedelta(days=10),
        ),
        _client(6, "kcr_0006", "Вектор", ClientType.WORKS_VIA_MP),
        _client(
            7,
            "kcr_0007",
            "Заря",
            ClientType.TECH_PARTNER,
            stage=WorkStage.WAITING_CLIENT_DEADLINE,
            assignee_id=OP2_ID,
            assignee_display_name="Волков Д. И.",
            next_contact_at=today + timedelta(days=3),
        ),
        _client(
            8,
            "kcr_0008",
            "Иртыш",
            ClientType.VIP,
            stage=WorkStage.SECOND_CALL,
            assignee_id=OP1_ID,
            assignee_display_name="Морозова А. В.",
            next_contact_at=today,
        ),
        _client(9, "kcr_0009", "Кедр", None),
        _client(10, "kcr_0010", "Ладога", ClientType.WORKS_VIA_MP),
    ]

    def snap(
        sid: int,
        cid: int,
        period: str,
        day: date,
        total: int,
        nt: int,
        category: DynamicsCategory | None = None,
        prev_nt: int | None = None,
    ) -> SnapshotView:
        return SnapshotView(
            id=sid,
            client_id=cid,
            reporting_period=period,
            snapshot_date=day,
            total_documents=total,
            not_transferred_documents=nt,
            dynamics_category=category,
            previous_not_transferred=prev_nt,
        )

    snapshots = [
        snap(1, 1, P1, D1, 100, 40, DynamicsCategory.FIRST_OCCURRENCE),
        snap(2, 1, P2, D2, 100, 45, DynamicsCategory.PERSISTENT, prev_nt=40),
        snap(3, 1, P3, D3, 100, 45, DynamicsCategory.PERSISTENT, prev_nt=45),
        snap(4, 2, P1, D1, 50, 5, DynamicsCategory.FIRST_OCCURRENCE),
        snap(5, 2, P2, D2, 50, 0, DynamicsCategory.NO_DEBT, prev_nt=5),
        snap(6, 2, P3, D3, 50, 10, DynamicsCategory.REAPPEARED, prev_nt=0),
        snap(7, 3, P3, D3, 80, 2, DynamicsCategory.NEWCOMER_RISK),
        snap(8, 4, P1, D1, 100, 30, DynamicsCategory.FIRST_OCCURRENCE),
        snap(9, 4, P2, D2, 100, 20, DynamicsCategory.DECREASING, prev_nt=30),
        snap(10, 4, P3, D3, 100, 10, DynamicsCategory.DECREASING, prev_nt=20),
        snap(11, 5, P1, D1, 100, 0, DynamicsCategory.NO_DEBT),
        snap(12, 5, P2, D2, 100, 0, DynamicsCategory.NO_DEBT, prev_nt=0),
        snap(13, 6, P1, D1, 60, 0, DynamicsCategory.NO_DEBT),
        snap(14, 6, P2, D2, 60, 0, DynamicsCategory.NO_DEBT, prev_nt=0),
        snap(15, 6, P3, D3, 60, 18, DynamicsCategory.FIRST_OCCURRENCE, prev_nt=0),
        snap(16, 7, P1, D1, 90, 0, DynamicsCategory.NO_DEBT),
        snap(17, 7, P2, D2, 90, 0, DynamicsCategory.NO_DEBT, prev_nt=0),
        snap(18, 7, P3, D3, 90, 9, DynamicsCategory.FIRST_OCCURRENCE, prev_nt=0),
        snap(19, 8, P1, D1, 40, 0, DynamicsCategory.NO_DEBT),
        snap(20, 8, P2, D2, 40, 0, DynamicsCategory.NO_DEBT, prev_nt=0),
        snap(21, 8, P3, D3, 40, 2, DynamicsCategory.FIRST_OCCURRENCE, prev_nt=0),
        snap(22, 10, P1, D1, 100, 0, DynamicsCategory.NO_DEBT),
        snap(23, 10, P2, D2, 100, 0, DynamicsCategory.NO_DEBT, prev_nt=0),
        snap(24, 10, P3, D3, 100, 25, DynamicsCategory.FIRST_OCCURRENCE, prev_nt=0),
        snap(25, 10, P3, D3B, 100, 25, DynamicsCategory.UNCHANGED_OR_GROWING, prev_nt=25),
    ]

    events = [
        EventView(
            id=1,
            client_id=2,
            type=ClientEventType.CALL,
            author_id=OP1_ID,
            author_username=OP1,
            created_at=datetime(2026, 11, 5, 12, 0, tzinfo=UTC),
            call_result=CallResult.CONNECTED,
            agreement="Передаст оригиналы до 20 ноября",
            client_deadline=date(2026, 11, 20),
            next_contact_at=today - timedelta(days=2),
        ),
        EventView(
            id=2,
            client_id=2,
            type=ClientEventType.COMMENT,
            author_id=OP1_ID,
            author_username=OP1,
            created_at=datetime(2026, 11, 4, 10, 0, tzinfo=UTC),
            comment="Отправили повторное письмо",
        ),
        EventView(
            id=3,
            client_id=2,
            type=ClientEventType.LETTER_SENT,
            author_id=OP1_ID,
            author_username=OP1,
            created_at=datetime(2026, 11, 1, 9, 0, tzinfo=UTC),
        ),
        EventView(
            id=4,
            client_id=6,
            type=ClientEventType.CALL,
            author_id=1,
            author_username="admin",
            created_at=datetime(2026, 10, 20, 15, 0, tzinfo=UTC),
            call_result=CallResult.NO_ANSWER,
        ),
    ]

    claims = [
        ClaimView(
            id=1,
            client_id=2,
            number="П-101",
            claim_date=date(2026, 10, 1),
            status=ClaimStatus.SENT,
            created_at=datetime(2026, 10, 1, tzinfo=UTC),
            sanctions=(
                SanctionView(
                    id=1,
                    claim_id=1,
                    name="Ограничение доступа",
                    status=SanctionStatus.APPLIED,
                    created_at=datetime(2026, 10, 5, tzinfo=UTC),
                ),
            ),
        ),
    ]
    return clients, snapshots, events, claims


class FakeDataSource:
    """In-memory read-only DataSourcePort with backend-like filtering and paging."""

    def __init__(
        self,
        clients: list[ClientView] | None = None,
        snapshots: list[SnapshotView] | None = None,
        events: list[EventView] | None = None,
        claims: list[ClaimView] | None = None,
        *,
        today: date = TODAY,
        taken_in_work: list[TakenInWorkClientView] | None = None,
        directory_claims: list[ClaimListItemView] | None = None,
    ) -> None:
        if clients is None:
            clients, snapshots, events, claims = build_universe(today)
        self.clients = list(clients)
        self.snapshots = list(snapshots or [])
        self.events = list(events or [])
        self.claims = list(claims or [])
        self.today = today
        self.taken_in_work = (
            list(taken_in_work)
            if taken_in_work is not None
            else default_taken_in_work(self.clients, self.snapshots, self.claims)
        )
        self.directory_claims = (
            list(directory_claims)
            if directory_claims is not None
            else default_directory_claims(self.clients, self.claims)
        )
        self.calls: list[str] = []
        self.bulk_calls: list[list[int]] = []  # client id lists of the bulk snapshot requests
        self.claims_status_calls: list[tuple[ClaimStatus, ...] | None] = []  # statuses of directory claims calls

    # -- helpers ---------------------------------------------------------------------

    def snapshots_of(self, client_id: int) -> list[SnapshotView]:
        return sorted((s for s in self.snapshots if s.client_id == client_id), key=lambda s: (s.snapshot_date, s.id))

    # -- DataSourcePort --------------------------------------------------------------

    async def list_clients(self, query: ClientQuery) -> Page:
        self.calls.append("list_clients")
        rows = list(self.clients)
        if query.search:
            needle = query.search.lower()
            rows = [c for c in rows if needle in c.kcr_code.lower() or needle in c.inn.lower()]
        if query.client_types:
            wanted = set(query.client_types)
            rows = [c for c in rows if wanted & set(c.client_types)]
        if query.stage is not None:
            rows = [c for c in rows if c.stage == query.stage]
        if query.assignee_id is not None:
            rows = [c for c in rows if c.assignee_id == query.assignee_id]
        if query.unassigned:
            rows = [c for c in rows if c.assignee_id is None]
        sort_key = {
            "id": lambda c: c.id,
            "kcrCode": lambda c: c.kcr_code,
            "inn": lambda c: c.inn,
            "organizationName": lambda c: c.organization_name,
            "stage": lambda c: c.stage.value,
            "nextContactAt": lambda c: (c.next_contact_at is None, c.next_contact_at or date.min),
        }[query.sort_by]
        rows.sort(key=sort_key, reverse=query.sort_dir == "desc")
        total = len(rows)
        start = query.page * query.size
        content = tuple(rows[start : start + query.size])
        return Page(
            content=content,
            page=query.page,
            size=query.size,
            total_elements=total,
            total_pages=(total + query.size - 1) // query.size,
        )

    async def get_client(self, client_id: int) -> ClientView | None:
        self.calls.append("get_client")
        return next((c for c in self.clients if c.id == client_id), None)

    async def list_snapshots(self, client_id: int, reporting_period: str | None = None) -> list[SnapshotView]:
        self.calls.append("list_snapshots")
        rows = self.snapshots_of(client_id)
        if reporting_period is not None:
            rows = [s for s in rows if s.reporting_period == reporting_period]
        return rows

    async def load_clients_overview(self) -> ClientsOverview:
        """The whole directory plus snapshot histories — the analytics load-all path."""
        self.calls.append("load_clients_overview")
        snapshots_by_client: dict[int, list[SnapshotView]] = {}
        for snapshot in sorted(self.snapshots, key=lambda s: (s.snapshot_date, s.id)):
            snapshots_by_client.setdefault(snapshot.client_id, []).append(snapshot)
        return ClientsOverview(clients=tuple(self.clients), snapshots_by_client=snapshots_by_client)

    async def list_snapshots_bulk(
        self,
        client_ids: Sequence[int],
        date_from: date | None = None,
        date_to: date | None = None,
    ) -> dict[int, list[SnapshotView]]:
        self.calls.append("list_snapshots_bulk")
        self.bulk_calls.append(list(client_ids))
        result: dict[int, list[SnapshotView]] = {}
        for client_id in client_ids:
            rows = self.snapshots_of(client_id)
            if date_from is not None:
                rows = [s for s in rows if s.snapshot_date >= date_from]
            if date_to is not None:
                rows = [s for s in rows if s.snapshot_date <= date_to]
            if rows:
                result[client_id] = rows
        return result

    async def list_events(self, client_id: int, page: int = 0, size: int = 20) -> Page:
        self.calls.append("list_events")
        rows = sorted(
            (e for e in self.events if e.client_id == client_id), key=lambda e: (e.created_at, e.id), reverse=True
        )
        total = len(rows)
        start = page * size
        return Page(
            content=tuple(rows[start : start + size]),
            page=page,
            size=size,
            total_elements=total,
            total_pages=(total + size - 1) // size,
        )

    async def list_claims(self, client_id: int) -> list[ClaimView]:
        self.calls.append("list_claims")
        return [c for c in self.claims if c.client_id == client_id]

    async def today_worklist(self, page: int = 0, size: int = 20) -> Page:
        self.calls.append("today_worklist")
        rows = sorted(
            (c for c in self.clients if c.next_contact_at is not None and c.next_contact_at <= self.today),
            key=lambda c: (c.next_contact_at, c.id),  # type: ignore[type-var]
        )
        total = len(rows)
        start = page * size
        return Page(
            content=tuple(rows[start : start + size]),
            page=page,
            size=size,
            total_elements=total,
            total_pages=(total + size - 1) // size,
        )

    async def list_taken_in_work(
        self, date_from: date, date_to: date, limit: int = 200
    ) -> ItemsPage[TakenInWorkClientView]:
        self.calls.append("list_taken_in_work")
        rows = sorted(
            (t for t in self.taken_in_work if date_from <= t.taken_at.date() <= date_to),
            key=lambda t: t.taken_at,
            reverse=True,  # contract: takenAt desc
        )
        total = len(rows)
        return ItemsPage(total=total, items=tuple(rows[:limit]))

    async def list_claims_by_statuses(
        self, statuses: Sequence[ClaimStatus] | None = None, limit: int = 200
    ) -> ItemsPage[ClaimListItemView]:
        self.calls.append("list_claims_by_statuses")
        self.claims_status_calls.append(tuple(statuses) if statuses else None)
        rows = list(self.directory_claims)
        if statuses:
            wanted = set(statuses)
            rows = [c for c in rows if c.status in wanted]
        rows.sort(key=lambda c: (c.claim_date, c.claim_id), reverse=True)
        total = len(rows)
        return ItemsPage(total=total, items=tuple(rows[:limit]))

    async def search_clients_by_debt_filters(
        self, min_untransferred_percent: float, had_untransferred_documents: bool = True
    ) -> list[DebtFilterClientView]:
        self.calls.append("search_clients_by_debt_filters")
        result: list[DebtFilterClientView] = []
        for client in sorted(self.clients, key=lambda c: c.id):
            history = self.snapshots_of(client.id)
            if had_untransferred_documents and not any(s.not_transferred_documents > 0 for s in history):
                continue
            latest = history[-1] if history else None
            percent = latest.untransferred_percent if latest else None
            if percent is None or percent < min_untransferred_percent:
                continue
            result.append(
                DebtFilterClientView(
                    client_id=client.id,
                    kcr_code=client.kcr_code,
                    organization_name=client.organization_name,
                    inn=client.inn,
                    stage=client.stage,
                    assignee_name=client.assignee_display_name,
                    total_documents=latest.total_documents if latest else None,
                    not_transferred_documents=latest.not_transferred_documents if latest else 0,
                    percent_not_transferred=percent,
                )
            )
        return result

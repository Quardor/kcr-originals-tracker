"""Read-only httpx adapter over the kcr-backend REST API (DataSourcePort).

The read-only invariant of ТЗ is enforced structurally: there is no method here
that could mutate anything. Every call is a GET; the single exception is the
read-only query ``POST /api/v1/worklist/preview`` — a pure filter computation on
the backend side (the same call the main UI makes for the list preview), it
changes nothing. Requests carry the user's access token verbatim, so kcr-backend
applies its own permission rules (operator sees own, admin sees all). The
transport is the one process-wide ``httpx.AsyncClient`` created in the
application lifespan; the user's token is attached per request, so one client
serves every caller.
"""

from __future__ import annotations

import asyncio
import logging
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import date
from time import monotonic
from typing import Any

import httpx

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
from kcr_ml.exceptions import (
    AccessDeniedError,
    AuthenticationRequiredError,
    BackendUnavailableError,
    ResourceNotFoundError,
)

logger = logging.getLogger(__name__)

_REQUEST_TIMEOUT = httpx.Timeout(15.0)

# Client ids per bulk snapshots request — the backend accepts 1..500, we stay below.
BULK_SNAPSHOTS_CHUNK = 200

# Clients overview (whole directory + snapshots in one call) is cached per user
# token, so the four concurrent analytics requests of one dashboard load share
# a single backend call instead of four identical ones.
OVERVIEW_CACHE_TTL_SECONDS = 30.0
_OVERVIEW_CACHE_MAX_ENTRIES = 128


@dataclass(slots=True)
class _OverviewCacheEntry:
    expires_at: float
    overview: ClientsOverview


_overview_cache: dict[str, _OverviewCacheEntry] = {}
_overview_locks: dict[str, asyncio.Lock] = {}


def reset_clients_overview_cache() -> None:
    """Drop every cached overview — a test and maintenance seam."""
    _overview_cache.clear()
    _overview_locks.clear()


def _prune_overview_cache(now: float) -> None:
    """Opportunistic cleanup: once the cache grows, drop its expired entries."""
    if len(_overview_cache) < _OVERVIEW_CACHE_MAX_ENTRIES:
        return
    for token, entry in list(_overview_cache.items()):
        if now >= entry.expires_at:
            del _overview_cache[token]


def create_backend_http_client(base_url: str) -> httpx.AsyncClient:
    """The single AsyncClient of the whole application (created in the lifespan, §4)."""
    return httpx.AsyncClient(base_url=base_url.rstrip("/"), timeout=_REQUEST_TIMEOUT)


class BackendApiDataSource:
    """Implements DataSourcePort on top of the backend REST API."""

    def __init__(
        self,
        base_url: str,
        token: str,
        client: httpx.AsyncClient | None = None,
        *,
        concurrency: int = 1,
    ) -> None:
        self._token = token
        self._owns_client = client is None
        self._client = client if client is not None else create_backend_http_client(base_url)
        self._concurrency = max(1, concurrency)

    async def aclose(self) -> None:
        """Close the transport — only when this instance owns it (not the shared client)."""
        if self._owns_client:
            await self._client.aclose()

    # ----------------------------------------------------------------------------------
    # HTTP plumbing
    # ----------------------------------------------------------------------------------

    async def _get(self, path: str, params: dict[str, Any] | None = None) -> httpx.Response:
        try:
            response = await self._client.get(
                path, params=self._clean(params), headers={"Authorization": f"Bearer {self._token}"}
            )
        except httpx.HTTPError as error:
            raise BackendUnavailableError(f"kcr-backend request failed: {error.__class__.__name__}") from error
        return self._ensure_ok(response, path)

    async def _post(self, path: str, payload: dict[str, Any]) -> httpx.Response:
        """POST used for read-only queries only (worklist preview) — no mutation path exists."""
        try:
            response = await self._client.post(path, json=payload, headers={"Authorization": f"Bearer {self._token}"})
        except httpx.HTTPError as error:
            raise BackendUnavailableError(f"kcr-backend request failed: {error.__class__.__name__}") from error
        return self._ensure_ok(response, path)

    @staticmethod
    def _ensure_ok(response: httpx.Response, path: str) -> httpx.Response:
        if response.status_code == 200:
            return response
        if response.status_code == 401:
            raise AuthenticationRequiredError("kcr-backend rejected the access token")
        if response.status_code == 403:
            raise AccessDeniedError("kcr-backend denied access to the requested data")
        if response.status_code == 404:
            raise ResourceNotFoundError(f"kcr-backend has no resource at {path}")
        raise BackendUnavailableError(f"kcr-backend returned HTTP {response.status_code} for {path}")

    @staticmethod
    def _clean(params: dict[str, Any] | None) -> dict[str, Any] | None:
        if params is None:
            return None
        return {key: value for key, value in params.items() if value is not None}

    @staticmethod
    def _json(response: httpx.Response) -> Any:
        try:
            return response.json()
        except ValueError as error:
            raise BackendUnavailableError("kcr-backend returned a non-JSON body") from error

    @staticmethod
    def _parse(raw: Any, mapper: Any, what: str) -> Any:
        try:
            return mapper(raw)
        except (KeyError, TypeError, ValueError) as error:
            logger.warning("Contract mismatch in %s: %s", what, error)
            raise BackendUnavailableError(f"kcr-backend response contract mismatch in {what}") from error

    # ----------------------------------------------------------------------------------
    # Parsers (strict: a contract mismatch is an explicit error, never partial data)
    # ----------------------------------------------------------------------------------

    @staticmethod
    def _parse_client(raw: dict[str, Any]) -> ClientView:
        # Displayed types = manual clientTypes ∪ auto newcomer (isNewcomer) — the
        # same union the main UI shows; unknown values are a contract break.
        types: list[ClientType] = []
        for value in raw.get("clientTypes") or ():
            client_type = ClientType(value)
            if client_type not in types:
                types.append(client_type)
        if raw.get("isNewcomer") and ClientType.NEWCOMER not in types:
            types.append(ClientType.NEWCOMER)
        return ClientView(
            id=int(raw["id"]),
            kcr_code=str(raw["kcrCode"]),
            inn=str(raw["inn"]),
            organization_name=str(raw["organizationName"]),
            kpp=raw.get("kpp"),
            internal_id=raw.get("internalId"),
            client_types=tuple(types),
            kcr_active=raw.get("kcrActive"),
            kcr_blocked=raw.get("kcrBlocked"),
            tariff=raw.get("tariff"),
            ekb_travel_time=raw.get("ekbTravelTime"),
            manager=raw.get("manager"),
            flags=tuple(raw.get("flags") or ()),
            contact_person=raw.get("contactPerson"),
            contact_phone=raw.get("contactPhone"),
            contact_email=raw.get("contactEmail"),
            stage=WorkStage(raw["stage"]) if raw.get("stage") else WorkStage.NOT_IN_WORK,
            assignee_id=raw.get("assigneeId"),
            assignee_display_name=raw.get("assigneeDisplayName"),
            next_contact_at=_parse_date(raw.get("nextContactAt")),
            created_at=_parse_datetime(raw.get("createdAt")),
        )

    @staticmethod
    def _parse_snapshot(raw: dict[str, Any]) -> SnapshotView:
        return SnapshotView(
            id=int(raw["id"]),
            client_id=int(raw["clientId"]),
            reporting_period=str(raw["reportingPeriod"]),
            snapshot_date=_parse_date(raw["snapshotDate"]),
            total_documents=raw.get("totalDocuments"),
            not_transferred_documents=int(raw["notTransferredDocuments"]),
            percent_not_transferred=raw.get("percentNotTransferred"),
            # the saved category — the single source of dynamics rules (item 42c)
            dynamics_category=DynamicsCategory(raw["dynamicsCategory"]) if raw.get("dynamicsCategory") else None,
            previous_not_transferred=raw.get("previousNotTransferred"),
        )

    @staticmethod
    def _parse_bulk_snapshots(raw: list[Any]) -> dict[int, list[SnapshotView]]:
        """One {clientId, snapshots} element per requested client that has snapshots."""
        result: dict[int, list[SnapshotView]] = {}
        for entry in raw:
            client_id = int(entry["clientId"])
            result[client_id] = [BackendApiDataSource._parse_snapshot(item) for item in entry.get("snapshots") or ()]
        return result

    @staticmethod
    def _parse_clients_overview(raw: dict[str, Any]) -> ClientsOverview:
        """{clients, snapshots} of GET /api/v1/clients/overview → grouped read-model."""
        clients = tuple(
            BackendApiDataSource._parse(item, BackendApiDataSource._parse_client, "overview client")
            for item in raw["clients"]
        )
        snapshots = [
            BackendApiDataSource._parse(item, BackendApiDataSource._parse_snapshot, "overview snapshot")
            for item in raw["snapshots"]
        ]
        snapshots_by_client: dict[int, list[SnapshotView]] = {}
        for snapshot in sorted(snapshots, key=lambda item: (item.snapshot_date, item.id)):
            snapshots_by_client.setdefault(snapshot.client_id, []).append(snapshot)
        return ClientsOverview(clients=clients, snapshots_by_client=snapshots_by_client)

    @staticmethod
    def _parse_event(raw: dict[str, Any]) -> EventView:
        return EventView(
            id=int(raw["id"]),
            client_id=int(raw["clientId"]),
            type=ClientEventType(raw["type"]),
            author_id=raw.get("authorId"),
            author_username=str(raw["authorUsername"]),
            created_at=_parse_datetime(raw["createdAt"]),
            comment=raw.get("comment"),
            call_result=CallResult(raw["callResult"]) if raw.get("callResult") else None,
            agreement=raw.get("agreement"),
            client_deadline=_parse_date(raw.get("clientDeadline")),
            next_contact_at=_parse_date(raw.get("nextContactAt")),
            record_url=raw.get("recordUrl"),
        )

    @staticmethod
    def _parse_claim(raw: dict[str, Any]) -> ClaimView:
        return ClaimView(
            id=int(raw["id"]),
            client_id=int(raw["clientId"]),
            number=str(raw["number"]),
            claim_date=_parse_date(raw["claimDate"]),
            incident_number=raw.get("incidentNumber"),
            received_by_client_at=_parse_date(raw.get("receivedByClientAt")),
            status=ClaimStatus(raw["status"]) if raw.get("status") else ClaimStatus.NEW,
            comment=raw.get("comment"),
            created_at=_parse_datetime(raw.get("createdAt")),
            sanctions=tuple(
                SanctionView(
                    id=int(item["id"]),
                    claim_id=int(item["claimId"]),
                    name=str(item["name"]),
                    status=SanctionStatus(item["status"]) if item.get("status") else SanctionStatus.PLANNED,
                    created_at=_parse_datetime(item.get("createdAt")),
                )
                for item in raw.get("sanctions") or ()
            ),
        )

    @staticmethod
    def _parse_page(raw: dict[str, Any], item_mapper: Any, what: str) -> Page:
        content = tuple(BackendApiDataSource._parse(item, item_mapper, what) for item in raw["content"])
        return Page(
            content=content,
            page=int(raw["page"]),
            size=int(raw["size"]),
            total_elements=int(raw["totalElements"]),
            total_pages=int(raw["totalPages"]),
        )

    @staticmethod
    def _parse_items_page(raw: dict[str, Any], item_mapper: Any, what: str) -> ItemsPage[Any]:
        items = tuple(BackendApiDataSource._parse(item, item_mapper, what) for item in raw["items"])
        total = BackendApiDataSource._parse(raw, lambda payload: int(payload["total"]), what)
        return ItemsPage(total=total, items=items)

    @staticmethod
    def _parse_taken_in_work_item(raw: dict[str, Any]) -> TakenInWorkClientView:
        return TakenInWorkClientView(
            client_id=int(raw["clientId"]),
            kcr_code=str(raw["kcrCode"]),
            client_name=str(raw["clientName"]),
            inn=str(raw["inn"]),
            taken_at=_parse_datetime(raw["takenAt"]),
            taken_by=raw.get("takenBy"),
            stage=WorkStage(raw["stage"]) if raw.get("stage") else None,
            assignee_name=raw.get("assigneeName"),
            in_work=bool(raw["inWork"]),
            current_untransferred_percent=raw.get("currentUntransferredPercent"),
            open_claims_count=int(raw["openClaimsCount"]),
        )

    @staticmethod
    def _parse_claim_list_item(raw: dict[str, Any]) -> ClaimListItemView:
        return ClaimListItemView(
            claim_id=int(raw["claimId"]),
            client_id=int(raw["clientId"]),
            kcr_code=str(raw["kcrCode"]),
            client_name=str(raw["clientName"]),
            number=str(raw["number"]),
            claim_date=_parse_date(raw["claimDate"]),
            incident_number=raw.get("incidentNumber"),
            status=ClaimStatus(raw["status"]) if raw.get("status") else ClaimStatus.NEW,
            received_by_client_at=_parse_date(raw.get("receivedByClientAt")),
        )

    @staticmethod
    def _parse_debt_filter_client(raw: dict[str, Any]) -> DebtFilterClientView:
        return DebtFilterClientView(
            client_id=int(raw["clientId"]),
            kcr_code=str(raw["kcrCode"]),
            organization_name=str(raw["organizationName"]),
            inn=raw.get("inn"),
            stage=WorkStage(raw["stage"]) if raw.get("stage") else None,
            assignee_name=raw.get("assigneeDisplayName"),
            total_documents=raw.get("totalDocuments"),
            not_transferred_documents=int(raw.get("notTransferredDocuments") or 0),
            percent_not_transferred=raw.get("percentNotTransferred"),
        )

    # ----------------------------------------------------------------------------------
    # DataSourcePort
    # ----------------------------------------------------------------------------------

    async def load_clients_overview(self) -> ClientsOverview:
        """The whole directory with snapshot histories — ONE GET /api/v1/clients/overview call.

        Results are cached ~``OVERVIEW_CACHE_TTL_SECONDS`` keyed by the user
        token with single-flight: concurrent callers of the same user share one
        backend call, so the four analytics requests of one page load hit the
        backend once. The cache lives on the module, not on the instance — the
        data source itself is per request.
        """
        entry = _overview_cache.get(self._token)
        now = monotonic()
        if entry is not None and now < entry.expires_at:
            return entry.overview
        lock = _overview_locks.setdefault(self._token, asyncio.Lock())
        async with lock:
            entry = _overview_cache.get(self._token)
            now = monotonic()
            if entry is not None and now < entry.expires_at:
                return entry.overview
            overview = await self._fetch_clients_overview()
            _overview_cache[self._token] = _OverviewCacheEntry(
                expires_at=monotonic() + OVERVIEW_CACHE_TTL_SECONDS, overview=overview
            )
            _prune_overview_cache(monotonic())
            # The lock is only needed while the entry is absent or stale; followers
            # that already hold a reference still wake up and hit the fresh cache.
            _overview_locks.pop(self._token, None)
            return overview

    async def _fetch_clients_overview(self) -> ClientsOverview:
        response = await self._get("/api/v1/clients/overview")
        raw = self._json(response)
        if not isinstance(raw, dict):
            raise BackendUnavailableError("kcr-backend clients overview response is not an object")
        return self._parse(raw, self._parse_clients_overview, "clients overview")

    async def list_clients(self, query: ClientQuery) -> Page:
        response = await self._get(
            "/api/v1/clients",
            {
                "search": query.search,
                "clientTypes": ",".join(item.value for item in query.client_types) or None,
                "stage": query.stage.value if query.stage else None,
                "assigneeId": query.assignee_id,
                "unassigned": query.unassigned,
                "page": query.page,
                "size": query.size,
                "sortBy": query.sort_by,
                "sortDir": query.sort_dir,
            },
        )
        return self._parse_page(self._json(response), self._parse_client, "clients page")

    async def get_client(self, client_id: int) -> ClientView | None:
        try:
            response = await self._get(f"/api/v1/clients/{client_id}")
        except ResourceNotFoundError:
            return None
        return self._parse(self._json(response), self._parse_client, "client")

    async def list_snapshots(self, client_id: int, reporting_period: str | None = None) -> list[SnapshotView]:
        response = await self._get(f"/api/v1/clients/{client_id}/snapshots", {"reportingPeriod": reporting_period})
        raw = self._json(response)
        if not isinstance(raw, list):
            raise BackendUnavailableError("kcr-backend snapshots response is not a list")
        return [self._parse(item, self._parse_snapshot, "snapshot") for item in raw]

    async def list_snapshots_bulk(
        self,
        client_ids: Sequence[int],
        date_from: date | None = None,
        date_to: date | None = None,
    ) -> Mapping[int, list[SnapshotView]]:
        """Snapshot histories of many clients via GET /api/v1/snapshots (item 41).

        Ids go in chunks of ``BULK_SNAPSHOTS_CHUNK``; the chunks run under a
        semaphore bounded by ``concurrency`` over the shared HTTP client.
        """
        ids = list(dict.fromkeys(client_ids))  # dedupe, preserve order
        chunks = [ids[start : start + BULK_SNAPSHOTS_CHUNK] for start in range(0, len(ids), BULK_SNAPSHOTS_CHUNK)]
        semaphore = asyncio.Semaphore(self._concurrency)

        async def fetch(chunk: list[int]) -> dict[int, list[SnapshotView]]:
            async with semaphore:
                response = await self._get(
                    "/api/v1/snapshots",
                    {
                        "clientIds": ",".join(str(client_id) for client_id in chunk),
                        "from": date_from.isoformat() if date_from else None,
                        "to": date_to.isoformat() if date_to else None,
                    },
                )
                raw = self._json(response)
                if not isinstance(raw, list):
                    raise BackendUnavailableError("kcr-backend bulk snapshots response is not a list")
                return self._parse(raw, self._parse_bulk_snapshots, "bulk snapshots")

        merged: dict[int, list[SnapshotView]] = {}
        for part in await asyncio.gather(*(fetch(chunk) for chunk in chunks)):
            merged.update(part)
        return merged

    async def list_events(self, client_id: int, page: int = 0, size: int = 20) -> Page:
        response = await self._get(f"/api/v1/clients/{client_id}/events", {"page": page, "size": size})
        return self._parse_page(self._json(response), self._parse_event, "events page")

    async def list_claims(self, client_id: int) -> list[ClaimView]:
        response = await self._get(f"/api/v1/clients/{client_id}/claims")
        raw = self._json(response)
        if not isinstance(raw, list):
            raise BackendUnavailableError("kcr-backend claims response is not a list")
        return [self._parse(item, self._parse_claim, "claim") for item in raw]

    async def today_worklist(self, page: int = 0, size: int = 20) -> Page:
        response = await self._get("/api/v1/worklist/today", {"page": page, "size": size})
        return self._parse_page(self._json(response), self._parse_client, "worklist page")

    async def list_taken_in_work(
        self, date_from: date, date_to: date, limit: int = 200
    ) -> ItemsPage[TakenInWorkClientView]:
        response = await self._get(
            "/api/v1/clients/taken-in-work",
            {"from": date_from.isoformat(), "to": date_to.isoformat(), "limit": limit},
        )
        return self._parse_items_page(self._json(response), self._parse_taken_in_work_item, "taken-in-work items")

    async def list_claims_by_statuses(
        self, statuses: Sequence[ClaimStatus] | None = None, limit: int = 200
    ) -> ItemsPage[ClaimListItemView]:
        response = await self._get(
            "/api/v1/claims",
            {
                "status": ",".join(status.value for status in statuses) if statuses else None,
                "limit": limit,
            },
        )
        return self._parse_items_page(self._json(response), self._parse_claim_list_item, "claims items")

    async def search_clients_by_debt_filters(
        self, min_untransferred_percent: float, had_untransferred_documents: bool = True
    ) -> list[DebtFilterClientView]:
        response = await self._post(
            "/api/v1/worklist/preview",
            {
                "minUntransferredPercent": min_untransferred_percent,
                "hadUntransferredDocuments": had_untransferred_documents,
            },
        )
        raw = self._json(response)
        if not isinstance(raw, list):
            raise BackendUnavailableError("kcr-backend worklist preview response is not a list")
        return [self._parse(item, self._parse_debt_filter_client, "worklist preview item") for item in raw]


def _parse_date(value: str | None) -> Any:
    if value is None:
        return None
    from datetime import date

    return date.fromisoformat(value)


def _parse_datetime(value: str | None) -> Any:
    if value is None:
        return None
    from datetime import datetime

    return datetime.fromisoformat(value.replace("Z", "+00:00"))

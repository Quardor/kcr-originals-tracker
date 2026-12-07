"""Unit tests of the bulk snapshots adapter (item 41): chunking, bounded concurrency, parsing.

Plus the clients-overview adapter (2026-12-06): one call for the whole directory,
per-token TTL cache with single-flight.
"""

from __future__ import annotations

import asyncio
import json
from collections.abc import Iterator
from datetime import UTC, date, datetime
from typing import Any

import httpx
import pytest

import kcr_ml.infrastructure.data.backend_api as backend_api_module
from kcr_ml.domain.model import ClaimStatus, ClientQuery, ClientType, ClientView, DynamicsCategory, WorkStage
from kcr_ml.exceptions import BackendUnavailableError
from kcr_ml.infrastructure.data.backend_api import BULK_SNAPSHOTS_CHUNK, BackendApiDataSource


@pytest.fixture(autouse=True)
def _clean_overview_cache() -> Iterator[None]:
    """The overview cache is module-level (shared across per-request data sources)."""
    backend_api_module.reset_clients_overview_cache()
    yield
    backend_api_module.reset_clients_overview_cache()


def _bulk_entry(client_id: int) -> dict[str, Any]:
    return {
        "clientId": client_id,
        "snapshots": [
            {
                "id": client_id * 10,
                "clientId": client_id,
                "reportingPeriod": "1 кв. 2026",
                "snapshotDate": "2026-04-15",
                "totalDocuments": 100,
                "notTransferredDocuments": 25,
                "percentNotTransferred": 25.0,
                "dynamicsCategory": "PERSISTENT",
                "previousNotTransferred": 20,
            }
        ],
    }


async def test_bulk_chunks_ids_by_200_and_keeps_bounded_concurrency() -> None:
    """920 ids → chunks of ≤200, run under the semaphore: at most `concurrency` in flight."""
    requests: list[list[int]] = []
    in_flight = 0
    max_in_flight = 0
    lock = asyncio.Lock()

    async def handler(request: httpx.Request) -> httpx.Response:
        nonlocal in_flight, max_in_flight
        ids = [int(value) for value in request.url.params["clientIds"].split(",")]
        requests.append(ids)
        async with lock:
            in_flight += 1
            max_in_flight = max(max_in_flight, in_flight)
        await asyncio.sleep(0.01)  # let the other chunks pile up
        async with lock:
            in_flight -= 1
        return httpx.Response(200, json=[_bulk_entry(client_id) for client_id in ids])

    transport = httpx.MockTransport(handler)
    client = httpx.AsyncClient(transport=transport, base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client, concurrency=3)
    try:
        ids = list(range(1, 921))  # 920 ids → 5 chunks (200/200/200/200/120)
        result = await source.list_snapshots_bulk(ids)
    finally:
        await client.aclose()

    assert [len(chunk) for chunk in requests] == [200, 200, 200, 200, 120]
    assert all(len(chunk) <= BULK_SNAPSHOTS_CHUNK for chunk in requests)
    assert sorted(result) == ids
    assert len(result[1]) == 1
    assert max_in_flight == 3  # exactly the configured concurrency, never more


async def test_bulk_handles_empty_and_deduplicated_ids() -> None:
    requests: list[list[int]] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        ids = [int(value) for value in request.url.params["clientIds"].split(",")]
        requests.append(ids)
        return httpx.Response(200, json=[])

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client, concurrency=2)
    try:
        result = await source.list_snapshots_bulk([7, 7, 3])
    finally:
        await client.aclose()

    assert requests == [[7, 3]]  # deduped, order preserved, clients without snapshots omitted
    assert result == {}


async def test_bulk_parses_saved_category_and_previous_count() -> None:
    """Item 42c: dynamicsCategory and previousNotTransferred are taken from the payload."""

    async def handler(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json=[_bulk_entry(5)])

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.list_snapshots_bulk([5])
    finally:
        await client.aclose()

    snapshot = result[5][0]
    assert snapshot.dynamics_category is DynamicsCategory.PERSISTENT
    assert snapshot.previous_not_transferred == 20


async def test_bulk_without_category_is_none_and_contract_break_is_explicit() -> None:
    """No saved category → None («unknown»); a broken contract is an explicit error."""

    async def handler(_request: httpx.Request) -> httpx.Response:
        entry = _bulk_entry(1)
        entry["snapshots"][0]["dynamicsCategory"] = None
        return httpx.Response(200, json=[entry])

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.list_snapshots_bulk([1])
        assert result[1][0].dynamics_category is None
    finally:
        await client.aclose()

    async def broken(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json=[{"snapshots": []}])  # clientId missing

    client2 = httpx.AsyncClient(transport=httpx.MockTransport(broken), base_url="http://backend.test")
    source2 = BackendApiDataSource("http://backend.test", "token", client2)
    try:
        with pytest.raises(BackendUnavailableError, match="contract mismatch"):
            await source2.list_snapshots_bulk([2])
    finally:
        await client2.aclose()


# --------------------------------------------------------------------------------------
# Directory endpoints added 2026-12-06: taken-in-work, claims by statuses, debt-filter preview
# --------------------------------------------------------------------------------------


def _taken_in_work_item(client_id: int) -> dict[str, Any]:
    return {
        "clientId": client_id,
        "kcrCode": f"kcr_{client_id:04d}",
        "clientName": f"Клиент-{client_id}",
        "inn": f"77000000{client_id}",
        "takenAt": "2026-07-28T10:00:00Z",
        "takenBy": "op.morozova",
        "stage": "FIRST_CALL",
        "assigneeName": "op.morozova",
        "inWork": True,
        "currentUntransferredPercent": 20.0,
        "openClaimsCount": 1,
    }


def _claim_list_item(claim_id: int, status: str) -> dict[str, Any]:
    return {
        "claimId": claim_id,
        "clientId": 2,
        "kcrCode": "kcr_0002",
        "clientName": "Бета-Групп",
        "number": f"П-10{claim_id}",
        "claimDate": "2026-10-01",
        "incidentNumber": None,
        "status": status,
        "receivedByClientAt": "2026-10-05" if status == "RECEIVED" else None,
    }


def _debt_filter_item(client_id: int) -> dict[str, Any]:
    return {
        "clientId": client_id,
        "kcrCode": f"kcr_{client_id:04d}",
        "inn": f"77000000{client_id}",
        "kpp": None,
        "organizationName": f"Клиент-{client_id}",
        "clientType": None,
        "stage": "SECOND_CALL",
        "assigneeId": 11,
        "assigneeDisplayName": "op.morozova",
        "nextContactAt": None,
        "totalDocuments": 100,
        "notTransferredDocuments": 45,
        "percentNotTransferred": 45.0,
        "dynamicsCategory": None,
        "previousNotTransferred": None,
        "reportingPeriod": None,
        "snapshotDate": None,
        "addedAt": None,
        "addedByDisplayName": None,
    }


async def test_taken_in_work_url_params_and_parsing() -> None:
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json={"total": 1, "items": [_taken_in_work_item(2)]})

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.list_taken_in_work(date(2026, 7, 25), date(2026, 7, 31))
        await source.list_taken_in_work(date(2026, 7, 25), date(2026, 7, 31), limit=50)
    finally:
        await client.aclose()

    assert requests[0].url.path == "/api/v1/clients/taken-in-work"
    assert requests[0].url.params["from"] == "2026-07-25"
    assert requests[0].url.params["to"] == "2026-07-31"
    assert requests[0].url.params["limit"] == "200"
    assert requests[1].url.params["limit"] == "50"
    assert result.total == 1
    item = result.items[0]
    assert item.client_id == 2
    assert item.client_name == "Клиент-2"
    assert item.taken_at == datetime(2026, 7, 28, 10, 0, tzinfo=UTC)
    assert item.stage is WorkStage.FIRST_CALL
    assert item.in_work is True
    assert item.current_untransferred_percent == 20.0
    assert item.open_claims_count == 1


async def test_claims_by_statuses_url_params_and_parsing() -> None:
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(
            200, json={"total": 2, "items": [_claim_list_item(1, "SENT"), _claim_list_item(2, "RECEIVED")]}
        )

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.list_claims_by_statuses([ClaimStatus.NEW, ClaimStatus.SENT])
        all_statuses = await source.list_claims_by_statuses(None, limit=500)
    finally:
        await client.aclose()

    assert requests[0].url.path == "/api/v1/claims"
    assert requests[0].url.params["status"] == "NEW,SENT"
    assert requests[0].url.params["limit"] == "200"
    assert "status" not in requests[1].url.params  # absent = all statuses
    assert requests[1].url.params["limit"] == "500"
    assert all_statuses.total == 2
    sent = result.items[0]
    assert sent.claim_id == 1
    assert sent.kcr_code == "kcr_0002"
    assert sent.status is ClaimStatus.SENT
    received = result.items[1]
    assert received.status is ClaimStatus.RECEIVED
    assert received.received_by_client_at == date(2026, 10, 5)


async def test_claims_items_contract_break_is_explicit() -> None:
    async def broken(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"items": [_claim_list_item(1, "SENT")]})  # total missing

    client = httpx.AsyncClient(transport=httpx.MockTransport(broken), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        with pytest.raises(BackendUnavailableError, match="contract mismatch"):
            await source.list_claims_by_statuses()
    finally:
        await client.aclose()


async def test_debt_filters_posts_read_only_preview_body() -> None:
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json=[_debt_filter_item(1)])

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.search_clients_by_debt_filters(10.0, True)
        await source.search_clients_by_debt_filters(0.0, False)
    finally:
        await client.aclose()

    assert requests[0].method == "POST"  # the one read-only query POST: preview computes, never mutates
    assert requests[0].url.path == "/api/v1/worklist/preview"
    assert json.loads(requests[0].content) == {"minUntransferredPercent": 10.0, "hadUntransferredDocuments": True}
    assert json.loads(requests[1].content)["hadUntransferredDocuments"] is False
    item = result[0]
    assert item.client_id == 1
    assert item.organization_name == "Клиент-1"
    assert item.stage is WorkStage.SECOND_CALL
    assert item.assignee_name == "op.morozova"
    assert item.not_transferred_documents == 45
    assert item.percent_not_transferred == 45.0


# --------------------------------------------------------------------------------------
# Clients overview (2026-12-06): one call for the whole directory, TTL cache, single-flight
# --------------------------------------------------------------------------------------


def _overview_client(client_id: int, **overrides: Any) -> dict[str, Any]:
    raw = {
        "id": client_id,
        "kcrCode": f"kcr_{client_id:04d}",
        "inn": f"77000000{client_id:02d}",
        "organizationName": f"Клиент-{client_id}",
        "kpp": None,
        "clientTypes": ["VIP"],
        "isNewcomer": False,
        "workStartDate": None,
        "stage": "FIRST_CALL",
        "assigneeId": 11,
        "assigneeDisplayName": "Морозова А. В." if client_id == 1 else None,
        "nextContactAt": "2026-11-06",
        "createdAt": "2025-06-01T00:00:00Z",
    }
    raw.update(overrides)
    return raw


def _overview_snapshot(snapshot_id: int, client_id: int, day: str) -> dict[str, Any]:
    return {
        "id": snapshot_id,
        "clientId": client_id,
        "reportingPeriod": "3 кв. 2026",
        "snapshotDate": day,
        "totalDocuments": 100,
        "notTransferredDocuments": 45,
        "percentNotTransferred": 45.0,
        "dynamicsCategory": "PERSISTENT",
        "previousNotTransferred": 40,
    }


def _overview_payload() -> dict[str, Any]:
    return {
        "clients": [_overview_client(1), _overview_client(2)],
        # deliberately out of order: parsing must group and sort by date, then id
        "snapshots": [
            _overview_snapshot(22, 1, "2026-10-15"),
            _overview_snapshot(21, 1, "2026-07-15"),
            _overview_snapshot(5, 2, "2026-07-15"),
        ],
    }


async def test_overview_one_call_parses_clients_and_groups_snapshots() -> None:
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json=_overview_payload())

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.load_clients_overview()
    finally:
        await client.aclose()

    assert len(requests) == 1  # the whole directory in ONE call — no paging
    assert requests[0].method == "GET"
    assert requests[0].url.path == "/api/v1/clients/overview"
    assert isinstance(result.clients[0], ClientView)
    first = result.clients[0]
    assert first.kcr_code == "kcr_0001"
    assert first.assignee_display_name == "Морозова А. В."
    assert result.clients[1].assignee_display_name is None  # null stays null
    assert sorted(result.snapshots_by_client) == [1, 2]
    history = result.snapshots_by_client[1]
    assert [snapshot.id for snapshot in history] == [21, 22]  # ordered by date even if payload is not


async def test_client_types_manual_union_auto_newcomer_without_duplicates() -> None:
    """Displayed types = manual clientTypes ∪ auto newcomer (isNewcomer), no duplicates."""

    async def handler(_request: httpx.Request) -> httpx.Response:
        payload = {
            "clients": [
                _overview_client(1),  # manual VIP only
                _overview_client(2, clientTypes=[], isNewcomer=True),  # auto newcomer only
                _overview_client(3, clientTypes=["VIP", "NEWCOMER"], isNewcomer=True),  # no duplicate
                _overview_client(4, clientTypes=["TECH_PARTNER", "WORKS_VIA_MP"]),  # several manual
            ],
            "snapshots": [],
        }
        return httpx.Response(200, json=payload)

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        result = await source.load_clients_overview()
    finally:
        await client.aclose()

    types = {item.kcr_code: item.client_types for item in result.clients}
    assert types["kcr_0001"] == (ClientType.VIP,)
    assert types["kcr_0002"] == (ClientType.NEWCOMER,)
    assert types["kcr_0003"] == (ClientType.VIP, ClientType.NEWCOMER)
    assert types["kcr_0004"] == (ClientType.TECH_PARTNER, ClientType.WORKS_VIA_MP)


async def test_list_clients_sends_client_types_comma_separated() -> None:
    """The directory filter is the multi-value clientTypes param, "any of" semantics."""
    requests: list[httpx.Request] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json={"content": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0})

    client = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        await source.list_clients(ClientQuery(client_types=(ClientType.VIP, ClientType.NEWCOMER)))
        await source.list_clients(ClientQuery())  # no filter → the param is absent
    finally:
        await client.aclose()

    assert requests[0].url.params["clientTypes"] == "VIP,NEWCOMER"
    assert "clientTypes" not in requests[1].url.params


async def test_overview_contract_break_is_explicit() -> None:
    async def broken(_request: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={"snapshots": []})  # clients missing

    client = httpx.AsyncClient(transport=httpx.MockTransport(broken), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token", client)
    try:
        with pytest.raises(BackendUnavailableError, match="contract mismatch"):
            await source.load_clients_overview()
    finally:
        await client.aclose()


async def test_overview_cache_is_shared_across_instances_of_the_same_token() -> None:
    """Per-request data sources of one user share the cached overview — one backend call."""
    calls = 0

    async def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(200, json=_overview_payload())

    http = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    first = BackendApiDataSource("http://backend.test", "token-a", http)
    second = BackendApiDataSource("http://backend.test", "token-a", http)
    other = BackendApiDataSource("http://backend.test", "token-b", http)
    try:
        await first.load_clients_overview()
        await second.load_clients_overview()
        await first.load_clients_overview()
        assert calls == 1  # same token, fresh TTL → cache hit every time
        await other.load_clients_overview()
        assert calls == 2  # another user token → its own call
    finally:
        await http.aclose()


async def test_overview_single_flight_concurrent_calls_share_one_request() -> None:
    """Four concurrent analytics requests of one page load → exactly one backend call."""
    calls = 0
    lock = asyncio.Lock()

    async def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        async with lock:
            calls += 1
        await asyncio.sleep(0.01)  # keep the first fetch in flight for the followers
        return httpx.Response(200, json=_overview_payload())

    http = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    try:
        sources = [BackendApiDataSource("http://backend.test", "token-a", http) for _ in range(4)]
        results = await asyncio.gather(*(item.load_clients_overview() for item in sources))
        assert calls == 1
        assert all(len(item.clients) == 2 for item in results)
    finally:
        await http.aclose()


async def test_overview_cache_expires_after_ttl(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(backend_api_module, "OVERVIEW_CACHE_TTL_SECONDS", 0.0)
    calls = 0

    async def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(200, json=_overview_payload())

    http = httpx.AsyncClient(transport=httpx.MockTransport(handler), base_url="http://backend.test")
    source = BackendApiDataSource("http://backend.test", "token-a", http)
    try:
        await source.load_clients_overview()
        await source.load_clients_overview()
        assert calls == 2  # TTL 0 → the entry is stale immediately, the second call refetches
    finally:
        await http.aclose()

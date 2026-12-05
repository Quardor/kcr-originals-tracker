"""Unit tests of the bulk snapshots adapter (item 41): chunking, bounded concurrency, parsing."""

from __future__ import annotations

import asyncio
from typing import Any

import httpx
import pytest

from kcr_ml.domain.model import DynamicsCategory
from kcr_ml.exceptions import BackendUnavailableError
from kcr_ml.infrastructure.data.backend_api import BULK_SNAPSHOTS_CHUNK, BackendApiDataSource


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

"""Integration: analytics endpoints (UC-4) through the ASGI transport."""

from __future__ import annotations

from typing import Any

import pytest
from fastapi.testclient import TestClient

from tests.fakes import FakeDataSource, synthetic_clients


def test_summary(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/analytics/summary", headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["totals"] == {"clients": 10, "withDebt": 8, "notTransferredDocuments": 121}
    assert body["byDynamicsCategory"]["PERSISTENT"] == 1
    assert body["byStage"]["IN_POOL"] == 2
    assert "generatedAt" in body
    assert body["scanned"] == 10
    assert body["truncated"] is False


def test_dynamics_series_shape(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/analytics/dynamics", headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    assert [row["period"] for row in body["series"]] == ["1 кв. 2026", "2 кв. 2026", "3 кв. 2026"]
    # canonical snake_case series keys per §7
    for key in (
        "no_debt",
        "first_occurrence",
        "decreasing",
        "unchanged_or_growing",
        "reappeared",
        "persistent",
        "newcomer_risk",
    ):
        assert key in body["series"][0]
    assert body["series"][2]["persistent"] == 1
    assert body["series"][2]["reappeared"] == 1
    assert body["scanned"] == 10
    assert body["truncated"] is False


def test_top_debt_limit(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/analytics/top-debt", params={"limit": 3}, headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    items = body["items"]
    assert [item["kcrCode"] for item in items] == ["kcr_0001", "kcr_0006", "kcr_0010"]
    assert items[0]["percentNotTransferred"] == 45
    assert body["scanned"] == 10
    assert body["truncated"] is False


def test_top_debt_assignee_display_name(client: TestClient, admin_headers: dict[str, str]) -> None:
    """assigneeDisplayName from the overview payload; null stays null for the unassigned."""
    response = client.get("/api/v1/ai/analytics/top-debt", params={"limit": 100}, headers=admin_headers)
    assert response.status_code == 200
    by_code = {item["kcrCode"]: item for item in response.json()["items"]}
    assert by_code["kcr_0002"]["assigneeDisplayName"] == "Морозова А. В."
    assert by_code["kcr_0001"]["assigneeDisplayName"] is None
    assert "assigneeUsername" not in by_code["kcr_0002"]  # the field is gone from the wire


def test_operators(client: TestClient, admin_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/ai/analytics/operators", headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    by_operator = {item["displayName"]: item for item in body["operators"]}
    assert by_operator["Морозова А. В."]["dueToday"] == 2
    assert body["totals"]["unassignedInPool"] == 2
    assert body["scanned"] == 10
    assert body["truncated"] is False


@pytest.mark.parametrize("path", ["/api/v1/ai/analytics/summary", "/api/v1/ai/analytics/dynamics"])
def test_directory_larger_than_the_old_cap_is_scanned_whole(
    app_factory: Any,
    admin_headers: dict[str, str],
    path: str,
) -> None:
    """No cap since 2026-12-06: a directory larger than the old 500 limit is scanned whole.

    A synthetic directory keeps the test fast; the point is that nothing cuts it.
    """
    source = FakeDataSource(clients=synthetic_clients(501), snapshots=[])
    app = app_factory(source)
    with TestClient(app) as full_client:
        response = full_client.get(path, headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["scanned"] == 501
    assert body["truncated"] is False


def test_top_debt_directory_larger_than_the_old_cap_is_scanned_whole(
    app_factory: Any,
    admin_headers: dict[str, str],
) -> None:
    source = FakeDataSource(clients=synthetic_clients(501), snapshots=[])
    app = app_factory(source)
    with TestClient(app) as full_client:
        response = full_client.get("/api/v1/ai/analytics/top-debt", headers=admin_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["items"] == []
    assert body["scanned"] == 501
    assert body["truncated"] is False

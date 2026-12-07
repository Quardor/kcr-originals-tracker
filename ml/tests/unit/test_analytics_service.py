"""Unit tests of analytics aggregation (UC-4) on the seeded universe."""

from __future__ import annotations

import pytest

from kcr_ml.application import analytics_service
from tests.fakes import TODAY, FakeDataSource, synthetic_clients


@pytest.fixture
def source() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


async def test_summary_counts(source: FakeDataSource) -> None:
    data = await analytics_service.summary(source)
    assert data["totals"] == {"clients": 10, "with_debt": 8, "not_transferred_documents": 121}
    assert data["by_dynamics_category"] == {  # type: ignore[comparison-overlap]
        "NO_DEBT": 1,
        "FIRST_OCCURRENCE": 3,
        "DECREASING": 1,
        "UNCHANGED_OR_GROWING": 1,
        "REAPPEARED": 1,
        "PERSISTENT": 1,
        "NEWCOMER_RISK": 1,
    }
    assert data["by_stage"] == {  # type: ignore[comparison-overlap]
        "NOT_IN_WORK": 4,
        "IN_POOL": 2,
        "FIRST_CALL": 1,
        "WAITING_CLIENT_DEADLINE": 1,
        "SECOND_CALL": 1,
        "COMPLETED": 1,
        "RECHECK": 0,
        "CLAIM_WORK": 0,
    }
    assert data["scanned"] == 10
    assert data["truncated"] is False


async def test_summary_loads_overview_once_not_per_client_requests(source: FakeDataSource) -> None:
    """Item 41: one overview call per load — no paging, no GET snapshots per client."""
    await analytics_service.summary(source)
    assert source.calls.count("load_clients_overview") == 1
    assert "list_clients" not in source.calls
    assert "list_snapshots" not in source.calls
    assert "list_snapshots_bulk" not in source.calls


async def test_summary_covers_the_whole_directory() -> None:
    """No cap since 2026-12-06: every client of the directory is scanned, truncated stays False."""
    source = FakeDataSource(clients=synthetic_clients(12), snapshots=[], today=TODAY)
    data = await analytics_service.summary(source)
    assert data["scanned"] == 12
    assert data["truncated"] is False
    assert data["totals"] == {"clients": 12, "with_debt": 0, "not_transferred_documents": 0}


async def test_dynamics_series_per_period(source: FakeDataSource) -> None:
    data = await analytics_service.dynamics_series(source)
    series = data["series"]
    assert [row["period"] for row in series] == ["1 кв. 2026", "2 кв. 2026", "3 кв. 2026"]
    p1 = series[0]
    assert p1["no_debt"] == 5  # clients 5, 6, 7, 8, 10
    assert p1["first_occurrence"] == 3  # clients 1, 2, 4
    p3 = series[2]
    assert p3["persistent"] == 1  # client 1
    assert p3["reappeared"] == 1  # client 2
    assert p3["newcomer_risk"] == 1  # client 3
    assert p3["decreasing"] == 1  # client 4
    assert p3["unchanged_or_growing"] == 1  # client 10
    assert p3["first_occurrence"] == 3  # clients 6, 7, 8
    assert p3["no_debt"] == 0
    assert data["scanned"] == 10
    assert data["truncated"] is False


async def test_top_debt_orders_by_percent(source: FakeDataSource) -> None:
    data = await analytics_service.top_debt(source, limit=5)
    codes = [item["kcr_code"] for item in data["items"]]
    assert codes == ["kcr_0001", "kcr_0006", "kcr_0010", "kcr_0002", "kcr_0004"]
    assert data["items"][0]["percent_not_transferred"] == 45  # type: ignore[index]
    assert data["scanned"] == 10
    assert data["truncated"] is False


async def test_top_debt_carries_assignee_display_name(source: FakeDataSource) -> None:
    """assigneeDisplayName of the overview payload rides along; null stays null."""
    data = await analytics_service.top_debt(source, limit=10)
    by_code = {item["kcr_code"]: item for item in data["items"]}
    assert by_code["kcr_0002"]["assignee_display_name"] == "Морозова А. В."
    assert by_code["kcr_0001"]["assignee_display_name"] is None  # no assignee


async def test_operators_load(source: FakeDataSource) -> None:
    data = await analytics_service.operators(source, TODAY)
    by_operator = {item["display_name"]: item for item in data["operators"]}
    assert by_operator["Морозова А. В."] == {"display_name": "Морозова А. В.", "in_work": 2, "due_today": 2}
    assert by_operator["Волков Д. И."] == {"display_name": "Волков Д. И.", "in_work": 2, "due_today": 0}
    assert data["totals"] == {"assigned": 4, "unassigned_in_pool": 2, "due_today": 2, "due_today_unassigned": 0}
    assert data["scanned"] == 10
    assert data["truncated"] is False

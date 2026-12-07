"""UC-4: dashboard aggregates — series, distributions and tops (ARCHITECTURE.md §2, §7).

Aggregation happens here, on top of the read-only API of kcr-backend; the LLM is
not involved at all. Numbers come exclusively from the data source. Clients and
snapshot histories come from the overview call — the whole directory, no cap
(2026-12-06: the AI_MAX_SCAN_CLIENTS limit is gone). Responses keep reporting
``scanned`` (total clients) and ``truncated`` (always False) so the wire format
is unchanged. Dynamics categories come from the snapshot payload saved by
kcr-backend (item 42c).
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, date, datetime

from kcr_ml.application.ports import DataSourcePort
from kcr_ml.domain import dynamics
from kcr_ml.domain.model import ClientView, DynamicsCategory, SnapshotView, WorkStage

# Series keys per ARCHITECTURE.md §7 — canonical enum names lower-cased.
DYNAMICS_SERIES_KEYS: tuple[str, ...] = tuple(c.value.lower() for c in DynamicsCategory)


@dataclass(frozen=True, slots=True)
class ClientWithSnapshots:
    """Client with its full snapshot history — the unit of all aggregates."""

    client: ClientView
    snapshots: list[SnapshotView]


@dataclass(frozen=True, slots=True)
class ClientsScan:
    """Clients with snapshot histories plus the scan counters kept for the wire format.

    The directory is loaded whole, so ``truncated`` is always False; ``scanned``
    is the total number of clients.
    """

    entries: list[ClientWithSnapshots]
    scanned: int
    truncated: bool


async def load_clients_with_snapshots(source: DataSourcePort) -> ClientsScan:
    """Load the whole client directory plus snapshot histories via the overview call.

    One request per page load per user (shared through the adapter cache)
    instead of one request per client (item 41). ``scanned`` is the total
    number of clients; ``truncated`` stays in the shape, always False.
    """
    overview = await source.load_clients_overview()
    entries = [
        ClientWithSnapshots(client=client, snapshots=list(overview.snapshots_by_client.get(client.id, ())))
        for client in overview.clients
    ]
    return ClientsScan(entries=entries, scanned=len(entries), truncated=False)


def _now() -> datetime:
    return datetime.now(UTC)


async def summary(source: DataSourcePort) -> dict[str, object]:
    """Counters: dynamics categories, work stages, debt totals."""
    scan = await load_clients_with_snapshots(source)
    by_category = {c.value: 0 for c in DynamicsCategory}
    by_stage = {s.value: 0 for s in WorkStage}
    with_debt = 0
    not_transferred_total = 0
    for entry in scan.entries:
        category = dynamics.current_category(entry.snapshots)
        if category is not None:
            by_category[category.value] += 1
        by_stage[entry.client.stage.value] += 1
        latest = dynamics.latest_snapshot(entry.snapshots)
        if latest is not None and latest.not_transferred_documents > 0:
            with_debt += 1
            not_transferred_total += latest.not_transferred_documents
    return {
        "generated_at": _now(),
        "totals": {
            "clients": scan.scanned,
            "with_debt": with_debt,
            "not_transferred_documents": not_transferred_total,
        },
        "by_dynamics_category": by_category,
        "by_stage": by_stage,
        "scanned": scan.scanned,
        "truncated": scan.truncated,
    }


async def dynamics_series(source: DataSourcePort) -> dict[str, object]:
    """Per-reporting-period counts of each dynamics category (chart-ready).

    The category of a period is the saved category of its last snapshot.
    """
    scan = await load_clients_with_snapshots(source)
    counts: dict[str, dict[str, int]] = {}
    period_last_date: dict[str, date] = {}
    for entry in scan.entries:
        for snapshot in entry.snapshots:
            current = period_last_date.get(snapshot.reporting_period)
            if current is None or snapshot.snapshot_date > current:
                period_last_date[snapshot.reporting_period] = snapshot.snapshot_date
        for period, snapshot in dynamics.last_snapshot_per_period(entry.snapshots).items():
            if snapshot.dynamics_category is None:  # no saved category — unknown, not counted
                continue
            bucket = counts.setdefault(period, dict.fromkeys(DYNAMICS_SERIES_KEYS, 0))
            bucket[snapshot.dynamics_category.value.lower()] += 1
    ordered_periods = sorted(counts, key=lambda p: (period_last_date.get(p, date.min), p))
    series = [{"period": period, **counts[period]} for period in ordered_periods]
    return {"series": series, "generated_at": _now(), "scanned": scan.scanned, "truncated": scan.truncated}


async def top_debt(
    source: DataSourcePort,
    limit: int,
) -> dict[str, object]:
    """Clients with the highest untransferred share (latest snapshot)."""
    scan = await load_clients_with_snapshots(source)
    rows: list[tuple[float, int, ClientView, SnapshotView]] = []
    for entry in scan.entries:
        latest = dynamics.latest_snapshot(entry.snapshots)
        if latest is None or latest.not_transferred_documents <= 0:
            continue
        percent = latest.untransferred_percent
        if percent is None:
            continue
        rows.append((percent, latest.not_transferred_documents, entry.client, latest))
    # stable order: kcr code ascending, then percent/count descending
    rows.sort(key=lambda row: row[2].kcr_code)
    rows.sort(key=lambda row: (row[0], row[1]), reverse=True)
    items = [
        {
            "kcr_code": client.kcr_code,
            "organization_name": client.organization_name,
            "assignee_display_name": client.assignee_display_name,
            "reporting_period": latest.reporting_period,
            "snapshot_date": latest.snapshot_date.isoformat(),
            "not_transferred_documents": latest.not_transferred_documents,
            "total_documents": latest.total_documents,
            "percent_not_transferred": percent,
        }
        for percent, _count, client, latest in rows[:limit]
    ]
    return {"items": items, "generated_at": _now(), "scanned": scan.scanned, "truncated": scan.truncated}


async def operators(source: DataSourcePort, today: date) -> dict[str, object]:
    """Operator load: clients in work and due for contact today, plus the unassigned pool."""
    overview = await source.load_clients_overview()
    clients = overview.clients
    # operator id → (display name, in work, due today); id is the grouping key,
    # the display name is the label (usernames no longer exist in the backend)
    per_operator: dict[int, tuple[str | None, int, int]] = {}
    unassigned_in_pool = 0
    unassigned_due_today = 0
    due_today_total = 0
    for client in clients:
        due = client.next_contact_at is not None and client.next_contact_at <= today
        if due:
            due_today_total += 1
        if client.assignee_id is None:
            if client.stage == WorkStage.IN_POOL:
                unassigned_in_pool += 1
            if due:
                unassigned_due_today += 1
            continue
        name, in_work, due_today = per_operator.get(client.assignee_id, (client.assignee_display_name, 0, 0))
        per_operator[client.assignee_id] = (name, in_work + 1, due_today + (1 if due else 0))
    operators_list = [
        {"display_name": name, "in_work": in_work, "due_today": due_today}
        for _operator_id, (name, in_work, due_today) in sorted(per_operator.items())
    ]
    return {
        "operators": operators_list,
        "totals": {
            "assigned": sum(in_work for _name, in_work, _due_today in per_operator.values()),
            "unassigned_in_pool": unassigned_in_pool,
            "due_today": due_today_total,
            "due_today_unassigned": unassigned_due_today,
        },
        "generated_at": _now(),
        "scanned": len(clients),
        "truncated": False,
    }

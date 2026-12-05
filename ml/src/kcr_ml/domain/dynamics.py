"""Snapshot recency helpers — the category comes from the backend payload (item 42c).

The dynamics rules have a single source: the Java ``DynamicsService`` of
kcr-backend computes and saves ``dynamicsCategory`` (and ``previousNotTransferred``)
on every snapshot (its ARCHITECTURE.md §11.2, migration V11). kcr-ml no longer
classifies snapshots itself — this module only orders snapshots deterministically
and reads the saved category back:

- the current category of a client is the ``dynamicsCategory`` of its last
  snapshot (by ``snapshot_date``, then ``id``);
- a snapshot without a saved category (``None``) means "unknown": consumers get
  ``None`` and must not invent a category.
"""

from __future__ import annotations

from collections.abc import Iterable

from kcr_ml.domain.model import DynamicsCategory, SnapshotView


def latest_snapshot(snapshots: Iterable[SnapshotView]) -> SnapshotView | None:
    """The client's latest snapshot (by snapshot_date, then id); None without snapshots."""
    ordered = sorted(snapshots, key=lambda s: (s.snapshot_date, s.id))
    return ordered[-1] if ordered else None


def current_category(snapshots: Iterable[SnapshotView]) -> DynamicsCategory | None:
    """Category of the client right now — that of its latest snapshot, saved by the backend.

    ``None`` when the client has no snapshots or its latest snapshot carries no
    saved category ("unknown").
    """
    latest = latest_snapshot(snapshots)
    return latest.dynamics_category if latest else None


def last_snapshot_per_period(snapshots: Iterable[SnapshotView]) -> dict[str, SnapshotView]:
    """Latest snapshot (by snapshot_date, then id) of each reporting period."""
    result: dict[str, SnapshotView] = {}
    for snapshot in snapshots:
        current = result.get(snapshot.reporting_period)
        if current is None or (snapshot.snapshot_date, snapshot.id) > (current.snapshot_date, current.id):
            result[snapshot.reporting_period] = snapshot
    return result

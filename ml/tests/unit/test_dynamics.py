"""Unit tests of the snapshot recency helpers (item 42c).

The Python classifier is gone: the category is read from the snapshot payload
saved by kcr-backend. This module guards that the classifier stays removed and
that the remaining helpers order snapshots and treat a missing category as
«unknown».
"""

from __future__ import annotations

from datetime import date

import kcr_ml.domain.dynamics as dynamics
from kcr_ml.domain.model import DynamicsCategory, SnapshotView

D1, D2, D3, D4 = date(2026, 1, 15), date(2026, 4, 15), date(2026, 7, 15), date(2026, 7, 22)


def snap(
    n: int,
    period: str,
    day: date,
    nt: int,
    total: int = 100,
    category: DynamicsCategory | None = None,
) -> SnapshotView:
    return SnapshotView(
        id=n,
        client_id=1,
        reporting_period=period,
        snapshot_date=day,
        total_documents=total,
        not_transferred_documents=nt,
        dynamics_category=category,
    )


def test_classifier_is_removed() -> None:
    """Single source of the rules is the backend: no Python classifier may come back."""
    for name in ("classify_snapshot", "classify_history", "is_newcomer", "PeriodCategory", "NEWCOMER_MONTHS"):
        assert not hasattr(dynamics, name)


def test_current_category_is_that_of_latest_snapshot() -> None:
    history = [
        snap(1, "P1", D1, 40, category=DynamicsCategory.FIRST_OCCURRENCE),
        snap(2, "P2", D2, 45, category=DynamicsCategory.PERSISTENT),
    ]
    assert dynamics.current_category(history) is DynamicsCategory.PERSISTENT
    assert dynamics.latest_snapshot(history).id == 2  # type: ignore[union-attr]


def test_latest_snapshot_orders_by_date_then_id() -> None:
    history = [
        snap(2, "P3", D3, 25, category=DynamicsCategory.FIRST_OCCURRENCE),
        snap(1, "P1", D1, 0, category=DynamicsCategory.NO_DEBT),
        snap(3, "P3", D3, 25, category=DynamicsCategory.UNCHANGED_OR_GROWING),  # same date, later id
    ]
    assert dynamics.current_category(history) is DynamicsCategory.UNCHANGED_OR_GROWING


def test_missing_category_is_unknown_not_an_error() -> None:
    """A snapshot without a saved category means «unknown» — None, no crash, no guessing."""
    history = [snap(1, "P1", D1, 30, category=None)]
    assert dynamics.current_category(history) is None
    assert dynamics.latest_snapshot(history) is not None


def test_empty_history_has_no_category() -> None:
    assert dynamics.current_category([]) is None
    assert dynamics.latest_snapshot([]) is None


def test_last_snapshot_per_period() -> None:
    history = [
        snap(1, "P3", D3, 25),
        snap(2, "P1", D1, 0),
        snap(3, "P3", D4, 25),  # later snapshot of the same period wins
        snap(4, "P2", D2, 0),
    ]
    periods = dynamics.last_snapshot_per_period(history)
    assert set(periods) == {"P1", "P2", "P3"}
    assert periods["P3"].id == 3
    assert periods["P1"].id == 2

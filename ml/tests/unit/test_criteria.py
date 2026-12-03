"""Unit tests of criteria filtering and deterministic scoring (UC-3 core)."""

from __future__ import annotations

import pytest

from kcr_ml.domain.criteria import ClientCriteria, ScoringWeights, matches, rank, score_client
from kcr_ml.domain.model import DynamicsCategory, WorkStage
from tests.fakes import LONG_AGO, OP1, OP1_ID, TODAY, ClientView, FakeDataSource


@pytest.fixture
def universe() -> FakeDataSource:
    return FakeDataSource(today=TODAY)


async def _entries(source: FakeDataSource) -> list[tuple[ClientView, list[object]]]:
    return [(client, await source.list_snapshots(client.id)) for client in source.clients]


async def _snapshots_by_id(source: FakeDataSource) -> dict[int, list[object]]:
    return {client.id: snapshots for client, snapshots in await _entries(source)}


def occupied_pool_client() -> ClientView:
    """An operator has taken this client, but its stage is still a pool stage (item 44)."""
    return ClientView(
        id=99,
        kcr_code="kcr_0099",
        inn="7700000099",
        organization_name="Занят-в-пуле",
        stage=WorkStage.IN_POOL,
        assignee_id=OP1_ID,
        assignee_username=OP1,
        created_at=LONG_AGO,
    )


async def test_matches_percent_and_type_filters(universe: FakeDataSource) -> None:
    criteria = ClientCriteria(exclude_client_types=["VIP"], min_untransferred_percent=25, in_work=False).normalized()
    matched = {
        client.kcr_code
        for client, snapshots in await _entries(universe)
        if matches(client, snapshots, criteria, TODAY)  # type: ignore[arg-type]
    }
    # kcr_0003 (NEWCOMER_RISK, 2.5%) is exempt from the min percent floor, like in the backend filter
    assert matched == {"kcr_0001", "kcr_0003", "kcr_0006", "kcr_0010"}


async def test_matches_dynamics_category_filter(universe: FakeDataSource) -> None:
    criteria = ClientCriteria(dynamics_categories=["REAPPEARED"]).normalized()
    matched = {
        client.kcr_code
        for client, snapshots in await _entries(universe)
        if matches(client, snapshots, criteria, TODAY)  # type: ignore[arg-type]
    }
    assert matched == {"kcr_0002"}


async def test_matches_overdue_contact(universe: FakeDataSource) -> None:
    criteria = ClientCriteria(next_contact_overdue=True).normalized()
    matched = {
        client.kcr_code
        for client, snapshots in await _entries(universe)
        if matches(client, snapshots, criteria, TODAY)  # type: ignore[arg-type]
    }
    assert matched == {"kcr_0002", "kcr_0008"}


async def test_score_is_explainable_and_bounded(universe: FakeDataSource) -> None:
    entries = {client.id: snapshots for client, snapshots in await _entries(universe)}
    client1 = next(c for c in universe.clients if c.id == 1)  # 45%, persistent
    scored = score_client(client1, entries[1], TODAY, ScoringWeights())  # type: ignore[arg-type]
    assert scored.score == 18 + 25  # 40 * 0.45 + 25 * 1.0
    assert any("45%" in reason for reason in scored.reasons)
    assert "динамика: Сохраняется длительно" in scored.reasons

    client8 = next(c for c in universe.clients if c.id == 8)  # VIP, contact due today, 5%
    vip_scored = score_client(client8, entries[8], TODAY, ScoringWeights())  # type: ignore[arg-type]
    assert vip_scored.score == round(40 * 0.05 + 25 * 0.6 + 20 * 0.8 + 10 * 0.9 + 5)


async def test_in_work_means_assignee_or_working_stage() -> None:
    occupied = occupied_pool_client()
    assert occupied.in_work is True

    free_pool = ClientView(
        id=98, kcr_code="kcr_0098", inn="7700000098", organization_name="Свободный-пул", stage=WorkStage.IN_POOL
    )
    assert free_pool.in_work is False


async def test_matches_in_work_filter_counts_occupied_pool_client(universe: FakeDataSource) -> None:
    occupied = occupied_pool_client()
    snapshots = await universe.list_snapshots(occupied.id)
    assert matches(occupied, snapshots, ClientCriteria(in_work=True).normalized(), TODAY) is True
    assert matches(occupied, snapshots, ClientCriteria(in_work=False).normalized(), TODAY) is False


async def test_min_percent_exempt_only_for_newcomer_risk(universe: FakeDataSource) -> None:
    entries = await _snapshots_by_id(universe)
    criteria = ClientCriteria(min_untransferred_percent=25).normalized()

    newcomer = next(c for c in universe.clients if c.kcr_code == "kcr_0003")  # NEWCOMER_RISK, 2.5%
    assert matches(newcomer, entries[newcomer.id], criteria, TODAY) is True  # type: ignore[arg-type]

    decreasing = next(c for c in universe.clients if c.kcr_code == "kcr_0004")  # DECREASING, 10%
    assert matches(decreasing, entries[decreasing.id], criteria, TODAY) is False  # type: ignore[arg-type]


async def test_reasons_use_russian_labels_never_enum_names(universe: FakeDataSource) -> None:
    entries = await _snapshots_by_id(universe)
    client2 = next(c for c in universe.clients if c.id == 2)  # FIRST_CALL, REAPPEARED
    scored = score_client(client2, entries[2], TODAY, ScoringWeights())  # type: ignore[arg-type]
    assert "этап: Первый звонок" in scored.reasons
    assert "динамика: Вернулся после погашения" in scored.reasons

    enum_names = {member.value for member in WorkStage} | {member.value for member in DynamicsCategory}
    for client in universe.clients:
        for reason in score_client(client, entries[client.id], TODAY, ScoringWeights()).reasons:  # type: ignore[arg-type]
            assert not any(name in reason for name in enum_names), reason


async def test_rank_orders_desc_and_caps(universe: FakeDataSource) -> None:
    criteria = ClientCriteria(min_untransferred_percent=25).normalized()
    ranked = rank(await _entries(universe), criteria, TODAY, ScoringWeights(), limit=2)  # type: ignore[arg-type]
    assert [item.client.kcr_code for item in ranked] == ["kcr_0001", "kcr_0010"]
    assert all(item.untransferred_percent is not None and item.untransferred_percent >= 25 for item in ranked)


async def test_rank_asc_direction(universe: FakeDataSource) -> None:
    criteria = ClientCriteria(min_untransferred_percent=25, sort_direction="asc").normalized()
    ranked = rank(await _entries(universe), criteria, TODAY, ScoringWeights(), limit=10)  # type: ignore[arg-type]
    scores = [item.score for item in ranked]
    assert scores == sorted(scores)


def test_normalized_rejects_bad_direction() -> None:
    with pytest.raises(ValueError, match="sort_direction"):
        ClientCriteria(sort_direction="random").normalized()

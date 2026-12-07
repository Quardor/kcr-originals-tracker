"""Unit tests of the selection criteria (UC-3): normalization and the in-work definition."""

from __future__ import annotations

from kcr_ml.domain.criteria import ClientCriteria
from kcr_ml.domain.model import WorkStage
from tests.fakes import LONG_AGO, OP1_ID, ClientView


def occupied_pool_client() -> ClientView:
    """An operator has taken this client, but its stage is still a pool stage (item 44)."""
    return ClientView(
        id=99,
        kcr_code="kcr_0099",
        inn="7700000099",
        organization_name="Занят-в-пуле",
        stage=WorkStage.IN_POOL,
        assignee_id=OP1_ID,
        created_at=LONG_AGO,
    )


async def test_in_work_means_assignee_or_working_stage() -> None:
    occupied = occupied_pool_client()
    assert occupied.in_work is True

    free_pool = ClientView(
        id=98, kcr_code="kcr_0098", inn="7700000098", organization_name="Свободный-пул", stage=WorkStage.IN_POOL
    )
    assert free_pool.in_work is False


def test_normalized_upper_cases_enum_names() -> None:
    """Enum names arrive normalized whatever case the LLM used; bounds pass through."""
    criteria = ClientCriteria(
        client_types=["vip", " tech_partner "],
        exclude_client_types=["works_via_mp"],
        dynamics_categories=["reappeared", "persistent"],
        min_untransferred_percent=25,
    ).normalized()
    assert criteria.client_types == ["VIP", "TECH_PARTNER"]
    assert criteria.exclude_client_types == ["WORKS_VIA_MP"]
    assert criteria.dynamics_categories == ["REAPPEARED", "PERSISTENT"]
    assert criteria.min_untransferred_percent == 25

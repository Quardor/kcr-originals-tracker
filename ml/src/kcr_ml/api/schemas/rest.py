"""REST request/response schemas (ARCHITECTURE.md §7)."""

from __future__ import annotations

from datetime import date, datetime

from pydantic import Field

from kcr_ml.api.schemas.common import ApiModel

# --------------------------------------------------------------------------------------
# UC-2: brief
# --------------------------------------------------------------------------------------


class ClientCardOut(ApiModel):
    id: int
    kcr_code: str
    organization_name: str
    inn: str
    # displayed type set: manual clientTypes plus the auto newcomer (isNewcomer)
    client_types: list[str] = Field(default_factory=list)
    stage: str
    assignee_display_name: str | None = None
    next_contact_at: date | None = None
    created_at: datetime | None = None
    contact_person: str | None = None
    contact_phone: str | None = None
    contact_email: str | None = None


class SnapshotOut(ApiModel):
    reporting_period: str
    snapshot_date: date
    total_documents: int | None = None
    not_transferred_documents: int
    percent_not_transferred: float | None = None


class EventOut(ApiModel):
    id: int
    type: str
    author_username: str
    created_at: datetime
    call_result: str | None = None
    agreement: str | None = None
    client_deadline: date | None = None
    next_contact_at: date | None = None
    comment: str | None = None


class SanctionOut(ApiModel):
    name: str
    status: str


class ClaimOut(ApiModel):
    number: str
    claim_date: date
    status: str
    sanctions: list[SanctionOut] = Field(default_factory=list)


class DynamicsOut(ApiModel):
    category: str
    description: str


class PeriodCategoryOut(ApiModel):
    period: str
    category: str


class BriefOut(ApiModel):
    client: ClientCardOut
    documents: SnapshotOut | None = None
    dynamics: DynamicsOut | None = None
    dynamics_history: list[PeriodCategoryOut] = Field(default_factory=list)
    recent_events: list[EventOut] = Field(default_factory=list)
    claims: list[ClaimOut] = Field(default_factory=list)
    next_action_date: date | None = None
    summary: str


# --------------------------------------------------------------------------------------
# UC-3: prioritize
# --------------------------------------------------------------------------------------


class PrioritizeRequest(ApiModel):
    prompt: str = Field(min_length=1, max_length=2000)


class CriteriaOut(ApiModel):
    """Formal selection criteria; the field set mirrors the backend's WorklistFilterRequest.

    None (absent on the wire) means the condition is not applied.
    """

    client_types: list[str] | None = None
    exclude_client_types: list[str] | None = None
    min_untransferred_percent: float | None = Field(default=None, ge=0, le=100)
    max_untransferred_percent: float | None = Field(default=None, ge=0, le=100)
    dynamics_categories: list[str] | None = None
    in_work: bool | None = None
    assigned: bool | None = None
    next_contact_overdue: bool | None = None
    has_debt: bool | None = None


class PrioritizeOut(ApiModel):
    criteria: CriteriaOut

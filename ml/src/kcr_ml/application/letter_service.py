"""UC-6: черновик письма из подтверждённых данных (без LLM).

Данные берутся только из источника kcr-backend: карточка клиента, последний
срез, звонок (явно выбранный или последний) и первая претензия. Недостающие
значения не выдумываются — рендер оставляет явные маркеры, а их подписи
возвращаются в ``missing``.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date, datetime

from kcr_ml.application.ports import DataSourcePort
from kcr_ml.domain.dynamics import latest_snapshot
from kcr_ml.domain.labels import dynamics_category_label
from kcr_ml.domain.letter_templates import (
    LetterTemplate,
    find_template,
    render,
    template_variable_keys,
)
from kcr_ml.domain.model import (
    CallResult,
    ClaimStatus,
    ClaimView,
    ClientEventType,
    ClientView,
    EventView,
    SnapshotView,
)
from kcr_ml.exceptions import ResourceNotFoundError

EVENTS_PAGE_SIZE = 100

CALL_VARIABLE_KEYS = frozenset({"call_date", "call_result", "agreement", "client_deadline"})

CALL_RESULT_LABELS: dict[CallResult, str] = {
    CallResult.CONNECTED: "связались",
    CallResult.NO_ANSWER: "не дозвонились",
    CallResult.CALLBACK_LATER: "договорились перезвонить позже",
    CallResult.WRONG_NUMBER: "неверный номер",
}

CLAIM_STATUS_LABELS: dict[ClaimStatus, str] = {
    ClaimStatus.NEW: "новая",
    ClaimStatus.SENT: "отправлена",
    ClaimStatus.RECEIVED: "получена",
    ClaimStatus.SATISFIED: "удовлетворена",
    ClaimStatus.CANCELLED: "отменена",
}


@dataclass(frozen=True, slots=True)
class LetterDraft:
    """Rendered draft with the list of values the operator must fill manually."""

    client_id: int
    template_id: str
    event_id: int | None
    subject: str
    body: str
    missing: tuple[str, ...]


def _format_date(value: date | datetime | None) -> str | None:
    return None if value is None else value.strftime("%d.%m.%Y")


def _format_percent(value: float | None) -> str | None:
    if value is None:
        return None
    return f"{value:.1f} %".replace(".", ",")


async def build_draft(
    source: DataSourcePort,
    client_id: int,
    template_id: str,
    event_id: int | None = None,
) -> LetterDraft:
    """Build a draft for one client and one template from confirmed data only."""
    template = find_template(template_id)
    if template is None:
        raise ResourceNotFoundError(f"Letter template not found: {template_id}")
    client = await source.get_client(client_id)
    if client is None:
        raise ResourceNotFoundError(f"Client not found: {client_id}")

    events_page = await source.list_events(client_id, page=0, size=EVENTS_PAGE_SIZE)
    events = [event for event in events_page.content if isinstance(event, EventView)]
    selected_event = _select_event(template, events, event_id)

    snapshots = await source.list_snapshots(client_id)
    claims = await source.list_claims(client_id)
    values = _collect_values(client, latest_snapshot(snapshots), selected_event, claims)
    subject, body, missing = render(template, values)
    return LetterDraft(
        client_id=client_id,
        template_id=template.id,
        event_id=selected_event.id if selected_event is not None else None,
        subject=subject,
        body=body,
        missing=tuple(missing),
    )


def _select_event(template: LetterTemplate, events: list[EventView], event_id: int | None) -> EventView | None:
    if event_id is not None:
        for event in events:
            if event.id == event_id:
                return event
        raise ResourceNotFoundError(f"Client event not found: {event_id}")
    if CALL_VARIABLE_KEYS & set(template_variable_keys(template)):
        calls = [event for event in events if event.type is ClientEventType.CALL]
        return calls[0] if calls else None
    return None


def _collect_values(
    client: ClientView,
    latest: SnapshotView | None,
    event: EventView | None,
    claims: list[ClaimView],
) -> dict[str, str | None]:
    values: dict[str, str | None] = {
        "client_code": client.kcr_code,
        "organization": client.organization_name,
        "inn": client.inn,
        "contact_person": client.contact_person,
        "next_contact_at": _format_date(client.next_contact_at),
    }
    if latest is not None:
        values.update(
            {
                "reporting_period": latest.reporting_period,
                "snapshot_date": _format_date(latest.snapshot_date),
                "total_documents": (str(latest.total_documents) if latest.total_documents is not None else None),
                "not_transferred": str(latest.not_transferred_documents),
                "percent_not_transferred": _format_percent(latest.untransferred_percent),
                "dynamics": (
                    dynamics_category_label(latest.dynamics_category) if latest.dynamics_category is not None else None
                ),
            }
        )
    if event is not None:
        values.update(
            {
                "call_date": _format_date(event.created_at),
                "call_result": (CALL_RESULT_LABELS.get(event.call_result) if event.call_result is not None else None),
                "agreement": event.agreement,
                "client_deadline": _format_date(event.client_deadline),
            }
        )
    if claims:
        claim = claims[0]
        values.update(
            {
                "claim_number": claim.number,
                "claim_date": _format_date(claim.claim_date),
                "claim_status": CLAIM_STATUS_LABELS.get(claim.status),
            }
        )
    return values

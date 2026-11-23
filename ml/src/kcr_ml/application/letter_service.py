"""UC-6: letter draft — deterministic fill of agreed templates from confirmed data.

Values come only from the client card, the latest snapshot, one call event and
the latest claim; anything absent stays an explicit marker. There is no LLM call
here and no sending: staff preview and edit the draft (sending is out of scope).
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import date

from kcr_ml.application.ports import DataSourcePort
from kcr_ml.domain import dynamics
from kcr_ml.domain.letter_templates import (
    CALL_RESULT_LABELS,
    CLAIM_STATUS_LABELS,
    LetterTemplate,
    find_template,
    render,
    template_variable_keys,
)
from kcr_ml.domain.model import ClaimView, ClientView, EventView, SnapshotView
from kcr_ml.exceptions import ResourceNotFoundError

EVENTS_PAGE_SIZE = 100

# Call-oriented variables: only templates using them auto-pick the latest call.
CALL_VARIABLE_KEYS = frozenset({"call_result", "agreement", "client_deadline"})


@dataclass(frozen=True, slots=True)
class LetterDraft:
    """Rendered draft: subject/body plus labels of variables that had no value."""

    template: LetterTemplate
    client_id: int
    event_id: int | None
    subject: str
    body: str
    missing_variables: tuple[str, ...]


def _format_date(value: date | None) -> str | None:
    return value.strftime("%d.%m.%Y") if value is not None else None


def _uses_call_event(template: LetterTemplate) -> bool:
    """Templates without call variables do not pull a call event implicitly."""
    return bool(CALL_VARIABLE_KEYS & set(template_variable_keys(template)))


def _select_event(events: list[EventView], event_id: int | None) -> EventView | None:
    """Requested event, or the latest call event when no event is chosen."""
    if event_id is not None:
        event = next((item for item in events if item.id == event_id), None)
        if event is None:
            raise ResourceNotFoundError(f"Event {event_id} not found for this client")
        return event
    return next((item for item in events if item.type.value == "CALL"), None)


def _collect_values(
    client: ClientView,
    snapshot: SnapshotView | None,
    event: EventView | None,
    claim: ClaimView | None,
) -> dict[str, str | None]:
    """Confirmed values only: absent fields stay None and render as markers."""
    values: dict[str, str | None] = {
        "client_name": client.organization_name,
        "kcr_code": client.kcr_code,
        "inn": client.inn,
        "contact_person": client.contact_person,
        "next_contact_at": _format_date(client.next_contact_at),
    }
    if snapshot is not None:
        percent = snapshot.untransferred_percent
        values.update(
            {
                "reporting_period": snapshot.reporting_period,
                "not_transferred": str(snapshot.not_transferred_documents),
                "total_documents": str(snapshot.total_documents) if snapshot.total_documents is not None else None,
                "percent": f"{percent:g}%" if percent is not None else None,
            }
        )
    if event is not None:
        values.update(
            {
                "call_result": CALL_RESULT_LABELS.get(event.call_result.value) if event.call_result else None,
                "agreement": event.agreement,
                "client_deadline": _format_date(event.client_deadline),
            }
        )
        if event.next_contact_at is not None:
            values["next_contact_at"] = _format_date(event.next_contact_at)
    if claim is not None:
        values.update(
            {
                "claim_number": claim.number,
                "claim_date": _format_date(claim.claim_date),
                "claim_status": CLAIM_STATUS_LABELS.get(claim.status.value),
            }
        )
    return values


async def build_draft(
    source: DataSourcePort,
    client_id: int,
    template_id: str,
    event_id: int | None = None,
) -> LetterDraft:
    """Render the agreed template for one client, using confirmed data only."""
    template = find_template(template_id)
    if template is None:
        raise ResourceNotFoundError(f"Letter template '{template_id}' not found")
    client = await source.get_client(client_id)
    if client is None:
        raise ResourceNotFoundError(f"Client {client_id} not found")

    snapshots = await source.list_snapshots(client_id)
    events_page = await source.list_events(client_id, page=0, size=EVENTS_PAGE_SIZE)
    events = [item for item in events_page.content if isinstance(item, EventView)]
    claims = await source.list_claims(client_id)

    claim = max(claims, key=lambda item: (item.claim_date, item.id)) if claims else None
    event = _select_event(events, event_id) if event_id is not None or _uses_call_event(template) else None
    values = _collect_values(client, dynamics.latest_snapshot(snapshots), event, claim)
    subject, body, missing = render(template, values)
    return LetterDraft(
        template=template,
        client_id=client.id,
        event_id=event.id if event is not None else None,
        subject=subject,
        body=body,
        missing_variables=missing,
    )

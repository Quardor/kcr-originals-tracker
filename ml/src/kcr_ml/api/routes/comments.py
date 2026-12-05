"""UC-6: AI revision of operator comments — REST route (both roles, §2).

Read-only: no data source dependency, nothing is persisted here. The backend
loads the authorized comments, calls this endpoint, shows the proposals to the
operator and saves only after explicit confirmation (backend contract, §7).
"""

from __future__ import annotations

from dataclasses import asdict
from datetime import UTC, datetime
from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_llm, get_principal, get_settings
from kcr_ml.api.schemas.rest import (
    ReviseCommentsOut,
    ReviseCommentsRequest,
    RevisionErrorOut,
    RevisionItemOut,
    RevisionSectionsOut,
)
from kcr_ml.application.ports import LlmPort
from kcr_ml.application.revision_service import RevisionItem, revise_comments
from kcr_ml.config import Settings
from kcr_ml.domain.model import Principal
from kcr_ml.exceptions import ValidationFailedError

router = APIRouter(prefix="/api/v1/ai", tags=["comments"])


@router.post("/comments/revise", response_model=ReviseCommentsOut)
async def revise_operator_comments(
    request: ReviseCommentsRequest,
    llm: Annotated[LlmPort, Depends(get_llm)],
    settings: Annotated[Settings, Depends(get_settings)],
    _principal: Annotated[Principal, Depends(get_principal)],
) -> ReviseCommentsOut:
    if len(request.items) > settings.ai_revision_max_items:
        raise ValidationFailedError(f"items must contain at most {settings.ai_revision_max_items} entries")
    items = [RevisionItem(text=item.text, event_id=item.event_id, created_at=item.created_at) for item in request.items]
    results = await revise_comments(llm, items, concurrency=settings.ai_revision_concurrency)
    return ReviseCommentsOut(
        client_id=request.client_id,
        results=[
            RevisionItemOut(
                event_id=result.item.event_id,
                created_at=result.item.created_at,
                status=result.status,
                sections=RevisionSectionsOut(**asdict(result.sections)) if result.sections is not None else None,
                revised_text=result.revised_text,
                error=RevisionErrorOut(code=result.error_code, message=result.error_message or "")
                if result.error_code is not None
                else None,
            )
            for result in results
        ],
        generated_at=datetime.now(UTC),
    )

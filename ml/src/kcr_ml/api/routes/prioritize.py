"""UC-3: priority selection — REST route (admin-only, §2).

The endpoint only extracts formal criteria from the administrator's text; the
backend proxy forwards them to the worklist preview/generation flow as is.
"""

from __future__ import annotations

from dataclasses import asdict
from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_llm, require_admin, require_internal_token
from kcr_ml.api.schemas.rest import CriteriaOut, PrioritizeOut, PrioritizeRequest
from kcr_ml.application.ports import LlmPort
from kcr_ml.application.prioritize_service import prioritize
from kcr_ml.domain.model import Principal

router = APIRouter(prefix="/api/v1/ai", tags=["prioritize"], dependencies=[Depends(require_internal_token)])


@router.post("/prioritize", response_model=PrioritizeOut, response_model_exclude_none=True)
async def prioritize_clients(
    request: PrioritizeRequest,
    llm: Annotated[LlmPort, Depends(get_llm)],
    _admin: Annotated[Principal, Depends(require_admin)],
) -> PrioritizeOut:
    criteria = await prioritize(llm, request.prompt)
    return PrioritizeOut(criteria=CriteriaOut(**asdict(criteria)))

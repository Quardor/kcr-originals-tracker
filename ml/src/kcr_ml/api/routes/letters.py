"""AI letter filling — REST route for kcr-backend (letters spec §8).

The caller is always kcr-backend: the router-level guard requires the internal
service token, and the asserted user identity is not needed here — access to
the client is decided by kcr-backend before it calls this endpoint.
"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_llm, require_internal_token
from kcr_ml.api.schemas.letters import LetterFillOut, LetterFillRequest
from kcr_ml.application.letter_service import fill_letter
from kcr_ml.application.ports import LlmPort

router = APIRouter(prefix="/api/v1/ai", tags=["letters"], dependencies=[Depends(require_internal_token)])


@router.post("/letters/fill", response_model=LetterFillOut)
async def fill_letter_template(
    request: LetterFillRequest,
    llm: Annotated[LlmPort, Depends(get_llm)],
) -> LetterFillOut:
    letter = await fill_letter(llm, request.template_subject, request.template_body, request.facts)
    return LetterFillOut(subject=letter.subject, body=letter.body)

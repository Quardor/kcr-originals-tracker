"""AI letter filling — REST route for kcr-backend (letters spec §8).

The caller is always kcr-backend: the router-level guard requires the internal
service token, and the asserted user identity is not needed here — access to
the client is decided by kcr-backend before it calls this endpoint.

The links and addresses for letter templates (doxiUrl, instructionUrl,
courierAddress, postAddress) come from this service's environment, not from
the request. Refusals before the LLM call travel as ``AppError`` on the §7
contract: 500 ``LETTER_ENV_NOT_CONFIGURED`` when the ML environment lacks a
configured value (server misconfiguration), 422 ``LETTER_FACT_MISSING`` when
a request fact is missing.
"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_llm, get_settings, require_internal_token
from kcr_ml.api.schemas.letters import LetterFillOut, LetterFillRequest
from kcr_ml.application.letter_service import EnvFact, fill_letter
from kcr_ml.application.ports import LlmPort
from kcr_ml.config import Settings

router = APIRouter(prefix="/api/v1/ai", tags=["letters"], dependencies=[Depends(require_internal_token)])


def _env_facts(settings: Settings) -> tuple[EnvFact, ...]:
    """Environment-backed letter values in their facts-key form."""
    return (
        EnvFact(key="doxiUrl", value=settings.doxi_url, env_var="DOXI_URL"),
        EnvFact(key="instructionUrl", value=settings.instruction_url, env_var="DOCS_INSTRUCTION_URL"),
        EnvFact(key="courierAddress", value=settings.courier_address, env_var="COURIER_ADDRESS"),
        EnvFact(key="postAddress", value=settings.post_address, env_var="POST_ADDRESS"),
    )


@router.post("/letters/fill", response_model=LetterFillOut)
async def fill_letter_template(
    request: LetterFillRequest,
    llm: Annotated[LlmPort, Depends(get_llm)],
    settings: Annotated[Settings, Depends(get_settings)],
) -> LetterFillOut:
    letter = await fill_letter(
        llm, request.template_subject, request.template_body, request.facts, env_facts=_env_facts(settings)
    )
    return LetterFillOut(subject=letter.subject, body=letter.body)

"""UC-6: letter templates catalog and deterministic draft generation.

Sending is out of scope: there is no send endpoint and no SMTP integration; the
draft is returned for preview and manual editing by staff (ARCHITECTURE.md §2).
"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_data_source, get_principal
from kcr_ml.api.schemas.rest import (
    DraftOut,
    DraftRequest,
    TemplateOut,
    TemplatesOut,
    TemplateVariableOut,
)
from kcr_ml.application.letter_service import build_draft
from kcr_ml.application.ports import DataSourcePort
from kcr_ml.domain.letter_templates import TEMPLATES, VARIABLES, template_variable_keys
from kcr_ml.domain.model import Principal

router = APIRouter(prefix="/api/v1/ai/letters", tags=["letters"])


@router.get("/templates", response_model=TemplatesOut)
async def list_templates(_principal: Annotated[Principal, Depends(get_principal)]) -> TemplatesOut:
    """Agreed templates with the variables each one uses."""
    return TemplatesOut(
        templates=[
            TemplateOut(
                id=template.id,
                name=template.name,
                description=template.description,
                subject=template.subject,
                variables=[
                    TemplateVariableOut(
                        key=key,
                        label=VARIABLES[key].label,
                        description=VARIABLES[key].description,
                    )
                    for key in template_variable_keys(template)
                ],
            )
            for template in TEMPLATES
        ]
    )


@router.post("/draft", response_model=DraftOut)
async def create_draft(
    request: DraftRequest,
    source: Annotated[DataSourcePort, Depends(get_data_source)],
    _principal: Annotated[Principal, Depends(get_principal)],
) -> DraftOut:
    """Render a draft from confirmed client/snapshot/call/claim data.

    Missing values stay explicit markers in the text and are listed in
    ``missingVariables``; nothing is sent — staff preview and edit the draft.
    """
    draft = await build_draft(source, request.client_id, request.template_id, request.event_id)
    return DraftOut(
        template_id=draft.template.id,
        template_name=draft.template.name,
        client_id=draft.client_id,
        event_id=draft.event_id,
        subject=draft.subject,
        body=draft.body,
        missing_variables=list(draft.missing_variables),
    )

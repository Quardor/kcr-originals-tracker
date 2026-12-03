"""UC-6: письма — каталог шаблонов и черновик (REST)."""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Depends

from kcr_ml.api.deps import get_data_source, get_principal, require_internal_token
from kcr_ml.api.schemas.rest import (
    DraftOut,
    DraftRequest,
    TemplateOut,
    TemplatesOut,
    TemplateVariableOut,
)
from kcr_ml.application.letter_service import build_draft
from kcr_ml.application.ports import DataSourcePort
from kcr_ml.domain.letter_templates import TEMPLATES, template_variable_keys, variable_info
from kcr_ml.domain.model import Principal

router = APIRouter(prefix="/api/v1/ai", tags=["letters"], dependencies=[Depends(require_internal_token)])


@router.get("/letters/templates", response_model=TemplatesOut)
async def letter_templates(
    _principal: Annotated[Principal, Depends(get_principal)],
) -> TemplatesOut:
    """Agreed templates with their confirmed-value variables."""
    return TemplatesOut(
        templates=[
            TemplateOut(
                id=template.id,
                name=template.name,
                description=template.description,
                variables=[
                    TemplateVariableOut(
                        key=key,
                        label=variable_info(key).label,
                        source=variable_info(key).source,
                    )
                    for key in template_variable_keys(template)
                ],
            )
            for template in TEMPLATES
        ]
    )


@router.post("/letters/draft", response_model=DraftOut)
async def letter_draft(
    payload: DraftRequest,
    source: Annotated[DataSourcePort, Depends(get_data_source)],
    _principal: Annotated[Principal, Depends(get_principal)],
) -> DraftOut:
    """Draft from confirmed client, snapshot, call and claim values."""
    draft = await build_draft(source, payload.client_id, payload.template_id, payload.event_id)
    return DraftOut(
        client_id=draft.client_id,
        template_id=draft.template_id,
        event_id=draft.event_id,
        subject=draft.subject,
        body=draft.body,
        missing=list(draft.missing),
    )

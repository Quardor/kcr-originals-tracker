"""Letter draft schemas (UC-6, ARCHITECTURE.md §7)."""

from __future__ import annotations

from pydantic import Field

from kcr_ml.api.schemas.common import ApiModel


class TemplateVariableOut(ApiModel):
    """One agreed variable of a template."""

    key: str
    label: str
    description: str


class TemplateOut(ApiModel):
    """Agreed template with the variables it uses (catalog item)."""

    id: str
    name: str
    description: str
    subject: str
    variables: list[TemplateVariableOut] = Field(default_factory=list)


class TemplatesOut(ApiModel):
    """Letter template catalog."""

    templates: list[TemplateOut] = Field(default_factory=list)


class DraftRequest(ApiModel):
    """Draft request: template + client, optional call event."""

    template_id: str = Field(min_length=1, max_length=64)
    client_id: int
    event_id: int | None = None


class DraftOut(ApiModel):
    """Draft for preview and manual editing; nothing is sent."""

    template_id: str
    template_name: str
    client_id: int
    event_id: int | None = None
    subject: str
    body: str
    missing_variables: list[str] = Field(default_factory=list)

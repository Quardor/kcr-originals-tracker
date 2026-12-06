"""REST schemas of POST /api/v1/ai/letters/fill (letters spec §8)."""

from __future__ import annotations

from kcr_ml.api.schemas.common import ApiModel


class LetterFillRequest(ApiModel):
    """Raw template plus the values dict; kcr-backend has already validated the extras."""

    template_subject: str
    template_body: str
    facts: dict[str, str]


class LetterFillOut(ApiModel):
    """Filled letter: placeholders replaced, the rest of the text unchanged."""

    subject: str
    body: str

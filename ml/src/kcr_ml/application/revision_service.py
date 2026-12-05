"""UC-6: AI revision of operator comments — one LLM call per item, ordered batch.

Read-only by design (ARCHITECTURE.md §1): the service never touches the data
source and never persists anything; the backend saves a revision only after the
operator explicitly confirms it. ``created_at`` comes from the backend metadata
verbatim and is never sent to the LLM; the LLM sees only the original text.

Per-item invalid structured output (after one corrective retry) degrades to an
item-level ERROR while the rest of the batch continues; transport errors
(``LlmTimeoutError``/``LlmUnavailableError``) propagate and fail the whole
request — it is idempotent, the backend may retry it.
"""

from __future__ import annotations

import asyncio
from dataclasses import dataclass
from datetime import datetime
from typing import Literal

from pydantic import BaseModel

from kcr_ml.application.ports import LlmPort
from kcr_ml.application.structured_output import complete_structured
from kcr_ml.domain.prompts import REVISION_SYSTEM_PROMPT, build_revision_user_prompt
from kcr_ml.domain.revision import (
    MAX_REVISION_LENGTH,
    MAX_SECTION_LENGTH,
    CommentSections,
    render_revision,
)
from kcr_ml.exceptions import LlmInvalidResponseError

# Stable client-facing message of an item-level ERROR; raw validation internals
# (possibly multiline Pydantic/JSON details) are never exposed in the response.
INVALID_REVISION_MESSAGE = "LLM failed to produce a valid comment revision"


class RevisionSectionsModel(BaseModel):
    """Boundary model of the LLM structured answer (snake_case JSON, §9)."""

    topic: str | None = None
    summary: str | None = None
    client_position: str | None = None
    documents: str | None = None
    agreements: str | None = None
    deadlines: str | None = None
    next_actions: str | None = None

    def to_domain(self) -> CommentSections:
        return CommentSections(
            topic=self.topic,
            summary=self.summary,
            client_position=self.client_position,
            documents=self.documents,
            agreements=self.agreements,
            deadlines=self.deadlines,
            next_actions=self.next_actions,
        ).normalized()


@dataclass(frozen=True, slots=True)
class RevisionItem:
    """One comment to revise: a post-call draft (no ids) or an existing event."""

    text: str
    event_id: int | None = None
    created_at: datetime | None = None


@dataclass(frozen=True, slots=True)
class RevisionResult:
    """Per-item outcome: OK with sections + rendered text, or ERROR with a code."""

    item: RevisionItem
    status: Literal["OK", "ERROR"]
    sections: CommentSections | None = None
    revised_text: str | None = None
    error_code: str | None = None
    error_message: str | None = None


async def _revise_one(llm: LlmPort, item: RevisionItem) -> RevisionResult:
    """Revise a single comment; only invalid structured output becomes item ERROR."""
    created_on = item.created_at.date() if item.created_at is not None else None

    def validate(model: RevisionSectionsModel) -> str | None:
        sections = model.to_domain()
        if not sections.has_content():
            return "all sections are empty"
        oversized = sections.oversized_section(MAX_SECTION_LENGTH)
        if oversized is not None:
            return f"section '{oversized}' exceeds {MAX_SECTION_LENGTH} characters"
        if len(render_revision(sections, created_on)) > MAX_REVISION_LENGTH:
            return f"rendered comment exceeds {MAX_REVISION_LENGTH} characters"
        return None

    messages: list[dict[str, str]] = [
        {"role": "system", "content": REVISION_SYSTEM_PROMPT},
        {"role": "user", "content": build_revision_user_prompt(item.text)},
    ]
    try:
        model = await complete_structured(llm, messages, RevisionSectionsModel, validate)
    except LlmInvalidResponseError:
        # stable public message; validation internals stay in the retry dialogue only
        return RevisionResult(
            item=item,
            status="ERROR",
            error_code=LlmInvalidResponseError.code,
            error_message=INVALID_REVISION_MESSAGE,
        )
    sections = model.to_domain()
    return RevisionResult(
        item=item,
        status="OK",
        sections=sections,
        revised_text=render_revision(sections, created_on),
    )


async def revise_comments(
    llm: LlmPort,
    items: list[RevisionItem],
    *,
    concurrency: int,
) -> list[RevisionResult]:
    """Revise every item with bounded parallelism; the result order matches the input.

    All started workers are always settled: a transport error of one item
    (``LlmTimeoutError``/``LlmUnavailableError``) is re-raised only after every
    sibling has finished, so no exception is left unretrieved; the request as a
    whole maps to the existing 504/502 handlers and is idempotent.
    """
    semaphore = asyncio.Semaphore(concurrency)

    async def worker(item: RevisionItem) -> RevisionResult:
        async with semaphore:
            return await _revise_one(llm, item)

    settled = await asyncio.gather(*(worker(item) for item in items), return_exceptions=True)
    results: list[RevisionResult] = []
    for outcome in settled:
        if isinstance(outcome, BaseException):
            raise outcome
        results.append(outcome)
    return results

"""Generic structured-completion helper: collect, strip fences, corrective retry.

Shared by use-cases that consume LLM output as data (ARCHITECTURE.md §9): the
answer is parsed into a Pydantic boundary model with at most two attempts; the
second attempt carries a corrective user message naming the validation error.
Transport errors (timeout/unavailable) propagate to the caller unchanged.
"""

from __future__ import annotations

import json
from collections.abc import Callable, Sequence

from pydantic import BaseModel, ValidationError

from kcr_ml.application.ports import LlmMessage, LlmPort, TextDelta, ToolCall
from kcr_ml.exceptions import LlmInvalidResponseError


async def collect_text(llm: LlmPort, messages: Sequence[LlmMessage]) -> str:
    """Concatenate the streamed text deltas of one completion."""
    parts: list[str] = []
    async for event in llm.chat_stream(messages):
        if isinstance(event, TextDelta):
            parts.append(event.text)
        elif isinstance(event, ToolCall):
            raise LlmInvalidResponseError("Unexpected tool call where plain text was expected")
    return "".join(parts)


def strip_code_fence(text: str) -> str:
    """Remove an optional markdown code fence around a JSON payload."""
    stripped = text.strip()
    if stripped.startswith("```"):
        lines = stripped.splitlines()
        lines[0] = lines[0].removeprefix("```json").removeprefix("```").strip()
        if len(lines) > 1 and lines[-1].strip().endswith("```"):
            lines = lines[:-1]
        stripped = "\n".join(lines).strip()
    return stripped


async def complete_structured[ModelT: BaseModel](
    llm: LlmPort,
    messages: list[dict[str, str]],
    model_type: type[ModelT],
    validate: Callable[[ModelT], str | None] | None = None,
) -> ModelT:
    """Parse one structured JSON answer with a single corrective retry.

    ``messages`` is mutated: the invalid assistant answer and a corrective user
    message are appended between attempts. ``validate`` may add semantic checks
    on top of the schema; returning a message marks the answer invalid.
    Raises ``LlmInvalidResponseError`` after the second invalid attempt.
    """
    last_error = "empty response"
    for _attempt in range(2):
        raw = await collect_text(llm, messages)
        try:
            model = model_type.model_validate(json.loads(strip_code_fence(raw)))
            if validate is not None:
                semantic_error = validate(model)
                if semantic_error is not None:
                    raise ValueError(semantic_error)
            return model
        except (json.JSONDecodeError, ValidationError, ValueError) as error:
            last_error = str(error)
            messages.append({"role": "assistant", "content": raw})
            messages.append(
                {
                    "role": "user",
                    "content": (
                        f"Ответ отклонён: {last_error}. Исправь указанную ошибку "
                        "(если превышен размер — сократи текст достаточно сильно) "
                        "и верни только корректный JSON по схеме, без пояснений."
                    ),
                }
            )
    raise LlmInvalidResponseError(f"LLM failed to produce valid structured output: {last_error}")

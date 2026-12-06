"""AI letter filling — values into the {{placeholder}} template, text untouched (letters spec §8).

kcr-backend composes the facts dict and re-validates the filled letter again
(LetterIntegrityValidator) before saving a draft; this use-case only inserts the
values via the LLM: validated JSON answer, one retry, then refusal.
"""

from __future__ import annotations

import json
from collections.abc import Mapping
from dataclasses import dataclass

from kcr_ml.application.ports import LlmPort, TextDelta, ToolCall
from kcr_ml.domain.letter_prompts import LETTER_FILL_SYSTEM_PROMPT, build_letter_fill_user_prompt
from kcr_ml.exceptions import LlmInvalidResponseError


@dataclass(frozen=True, slots=True)
class FilledLetter:
    """Filled subject and body: every placeholder replaced by a value from the facts dict."""

    subject: str
    body: str


def _strip_code_fence(text: str) -> str:
    stripped = text.strip()
    if stripped.startswith("```"):
        lines = stripped.splitlines()
        lines[0] = lines[0].removeprefix("```json").removeprefix("```").strip()
        if len(lines) > 1 and lines[-1].strip().endswith("```"):
            lines = lines[:-1]
        stripped = "\n".join(lines).strip()
    return stripped


async def _collect_text(llm: LlmPort, messages: list[dict[str, str]]) -> str:
    parts: list[str] = []
    async for event in llm.chat_stream(messages):
        if isinstance(event, TextDelta):
            parts.append(event.text)
        elif isinstance(event, ToolCall):
            raise LlmInvalidResponseError("Unexpected tool call where plain text was expected")
    return "".join(parts)


def _parse_filled_letter(raw: str) -> FilledLetter:
    """The LLM answer is valid when it parses as JSON with non-empty subject/body and no {{ left."""
    try:
        data = json.loads(_strip_code_fence(raw))
    except json.JSONDecodeError as error:
        raise ValueError(f"response is not valid JSON: {error}") from error
    if not isinstance(data, dict):
        raise ValueError("response is not a JSON object")
    subject = data.get("subject")
    body = data.get("body")
    if not isinstance(subject, str) or not subject.strip():
        raise ValueError("subject is missing or empty")
    if not isinstance(body, str) or not body.strip():
        raise ValueError("body is missing or empty")
    if "{{" in subject or "{{" in body:
        raise ValueError("a placeholder is left unfilled")
    return FilledLetter(subject=subject, body=body)


async def fill_letter(
    llm: LlmPort, template_subject: str, template_body: str, facts: Mapping[str, str]
) -> FilledLetter:
    """Fill the template via the LLM; one retry on an invalid answer, then refusal.

    The only work of the endpoint: exactly one LLM call per attempt, no data
    access — the template and values travel as is, kcr-backend owns the letter.
    """
    messages = [
        {"role": "system", "content": LETTER_FILL_SYSTEM_PROMPT},
        {"role": "user", "content": build_letter_fill_user_prompt(template_subject, template_body, facts)},
    ]
    last_error = "empty response"
    for _attempt in range(2):
        raw = await _collect_text(llm, messages)
        try:
            return _parse_filled_letter(raw)
        except ValueError as error:
            last_error = str(error)
            messages.append({"role": "assistant", "content": raw})
            messages.append(
                {
                    "role": "user",
                    "content": f"Невалидный ответ ({last_error}). Верни только корректный JSON по схеме.",
                }
            )
    raise LlmInvalidResponseError(f"LLM failed to produce a valid filled letter: {last_error}")

"""AI letter filling — values into the {{placeholder}} template, text untouched (letters spec §8).

kcr-backend composes the facts dict and re-validates the filled letter again
(LetterIntegrityValidator) before saving a draft; this use-case only inserts the
values via the LLM: validated JSON answer, one retry, then refusal.

Some values do not travel in the request any more: the links and addresses the
operator used to type (doxiUrl, instructionUrl, courierAddress, postAddress)
come from this service's own environment, are merged into the facts before the
LLM call (environment wins) and must survive into the answer verbatim.
"""

from __future__ import annotations

import json
import re
from collections.abc import Mapping, Sequence
from dataclasses import dataclass

from kcr_ml.application.ports import LlmPort, TextDelta, ToolCall
from kcr_ml.domain.letter_prompts import LETTER_FILL_SYSTEM_PROMPT, build_letter_fill_user_prompt
from kcr_ml.exceptions import LetterEnvNotConfiguredError, LetterFactMissingError, LlmInvalidResponseError

# Same placeholder shape as kcr-backend's LetterIntegrityValidator.
PLACEHOLDER_PATTERN = re.compile(r"\{\{([A-Za-z0-9]+)\}\}")


@dataclass(frozen=True, slots=True)
class EnvFact:
    """One environment-backed letter value: facts key, raw value and its variable name."""

    key: str
    value: str
    env_var: str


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


def _placeholders(*texts: str) -> list[str]:
    """Unique placeholders in order of first occurrence across the given texts."""
    seen: dict[str, None] = {}
    for text in texts:
        for match in PLACEHOLDER_PATTERN.finditer(text):
            seen.setdefault(match.group(1), None)
    return list(seen)


def _normalize(text: str) -> str:
    """Whitespace normalization of kcr-backend's LetterIntegrityValidator."""
    return re.sub(r"\s+", " ", text).strip()


def _check_env_values_verbatim(letter: FilledLetter, used_env_facts: Sequence[EnvFact]) -> None:
    """Every env-backed value the template uses must survive into the answer verbatim."""
    for fact in used_env_facts:
        expected = _normalize(fact.value)
        if not expected:
            continue
        if expected not in _normalize(letter.subject) and expected not in _normalize(letter.body):
            raise ValueError(f"the answer does not contain the {fact.env_var} value ({{{fact.key}}}) verbatim")


async def fill_letter(
    llm: LlmPort,
    template_subject: str,
    template_body: str,
    facts: Mapping[str, str],
    env_facts: Sequence[EnvFact] = (),
) -> FilledLetter:
    """Fill the template via the LLM; one retry on an invalid answer, then refusal.

    The only work of the endpoint: exactly one LLM call per attempt, no data
    access — the template and values travel as is, kcr-backend owns the letter.
    Before the first call the environment-backed values are merged into the
    facts (environment wins) and every placeholder in the template must have a
    non-blank value, otherwise the letter is refused without calling the LLM.
    """
    used_keys = _placeholders(template_subject, template_body)
    missing_env_vars = [fact.env_var for fact in env_facts if fact.key in used_keys and not fact.value.strip()]
    if missing_env_vars:
        raise LetterEnvNotConfiguredError(f"ML environment is not configured: {', '.join(missing_env_vars)}")

    merged = {**facts, **{fact.key: fact.value for fact in env_facts if fact.value.strip()}}
    for key in used_keys:
        value = merged.get(key)
        if value is None or not value.strip():
            raise LetterFactMissingError(f"Missing value for the placeholder {{{{{key}}}}}")
    used_env_facts = [fact for fact in env_facts if fact.key in used_keys]

    messages = [
        {"role": "system", "content": LETTER_FILL_SYSTEM_PROMPT},
        {"role": "user", "content": build_letter_fill_user_prompt(template_subject, template_body, merged)},
    ]
    last_error = "empty response"
    for _attempt in range(2):
        raw = await _collect_text(llm, messages)
        try:
            letter = _parse_filled_letter(raw)
            _check_env_values_verbatim(letter, used_env_facts)
            return letter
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

"""Unit tests of the letter-fill use-case: values into the template, text untouched."""

from __future__ import annotations

import json

import pytest

from kcr_ml.application.letter_service import fill_letter
from kcr_ml.application.ports import ToolCall
from kcr_ml.domain.letter_prompts import LETTER_FILL_SYSTEM_PROMPT, build_letter_fill_user_prompt
from kcr_ml.exceptions import LlmInvalidResponseError
from tests.fakes import ScriptedLlm, text_script

FACTS = {"organizationName": "ООО «Ромашка»", "period": "за 3 квартал 2026 года"}
FILLED_JSON = json.dumps(
    {
        "subject": "Задолженность по документам ООО «Ромашка», код КЦР kcr_0001",
        "body": "Добрый день!\n\nЖдём документы за 3 квартал 2026 года до 20 декабря.",
    }
)


async def test_fill_letter_happy_path() -> None:
    """One LLM call: the system prompt verbatim, the template and facts in the user message."""
    llm = ScriptedLlm([text_script(FILLED_JSON)])
    letter = await fill_letter(llm, "Тема {{organizationName}}", "Текст {{period}}", FACTS)
    assert letter.subject == "Задолженность по документам ООО «Ромашка», код КЦР kcr_0001"
    assert letter.body == "Добрый день!\n\nЖдём документы за 3 квартал 2026 года до 20 декабря."
    assert len(llm.calls) == 1
    messages = llm.calls[0]["messages"]
    assert messages[0]["role"] == "system"
    assert messages[0]["content"] == LETTER_FILL_SYSTEM_PROMPT
    user_message = messages[1]["content"]
    assert "Тема {{organizationName}}" in user_message
    assert "Текст {{period}}" in user_message
    assert "за 3 квартал 2026 года" in user_message


async def test_fill_letter_retry_on_invalid_then_valid() -> None:
    llm = ScriptedLlm([text_script("Вот ваше письмо: ..."), text_script(FILLED_JSON)])
    letter = await fill_letter(llm, "Тема", "Текст", FACTS)
    assert "Ждём документы" in letter.body
    assert len(llm.calls) == 2
    retry_messages = llm.calls[1]["messages"]
    assert retry_messages[-2]["role"] == "assistant"
    assert "Невалидный ответ" in retry_messages[-1]["content"]


async def test_fill_letter_code_fence_is_stripped() -> None:
    fenced = f"```json\n{FILLED_JSON}\n```"
    llm = ScriptedLlm([text_script(fenced)])
    letter = await fill_letter(llm, "Тема", "Текст", FACTS)
    assert "до 20 декабря" in letter.body
    assert len(llm.calls) == 1


async def test_two_invalid_attempts_refuse() -> None:
    llm = ScriptedLlm([text_script("nope"), text_script("still not json")])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)
    assert len(llm.calls) == 2


async def test_non_json_object_is_invalid() -> None:
    not_object = json.dumps(["subject", "body"])
    llm = ScriptedLlm([text_script(not_object), text_script(not_object)])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)
    assert len(llm.calls) == 2


async def test_empty_subject_is_invalid() -> None:
    empty_subject = json.dumps({"subject": "   ", "body": "Текст письма"})
    llm = ScriptedLlm([text_script(empty_subject), text_script(empty_subject)])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)


async def test_empty_body_is_invalid() -> None:
    empty_body = json.dumps({"subject": "Тема письма", "body": ""})
    llm = ScriptedLlm([text_script(empty_body), text_script(empty_body)])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)


async def test_leftover_placeholder_is_invalid() -> None:
    leftover = json.dumps({"subject": "Тема письма", "body": "Добрый день, {{contactFullName}}!!!"})
    llm = ScriptedLlm([text_script(leftover), text_script(leftover)])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)
    assert len(llm.calls) == 2


async def test_tool_call_is_refused_without_retry() -> None:
    """A ToolCall where plain text was expected fails immediately (the _collect_text contract)."""
    llm = ScriptedLlm([[ToolCall(id="1", name="search_clients", arguments={})]])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, "Тема", "Текст", FACTS)
    assert len(llm.calls) == 1


def test_user_prompt_contains_template_and_facts() -> None:
    prompt = build_letter_fill_user_prompt("Тема {{kcrCode}}", "Привет, {{contactFullName}}", {"kcrCode": "kcr_0001"})
    assert "Тема {{kcrCode}}" in prompt
    assert "Привет, {{contactFullName}}" in prompt
    assert '"kcrCode": "kcr_0001"' in prompt

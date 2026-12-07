"""Unit tests of the letter-fill use-case: values into the template, text untouched."""

from __future__ import annotations

import json

import pytest

from kcr_ml.application.letter_service import EnvFact, fill_letter
from kcr_ml.application.ports import ToolCall
from kcr_ml.domain.letter_prompts import LETTER_FILL_SYSTEM_PROMPT, build_letter_fill_user_prompt
from kcr_ml.exceptions import LetterEnvNotConfiguredError, LetterFactMissingError, LlmInvalidResponseError
from tests.fakes import ScriptedLlm, text_script

FACTS = {"organizationName": "ООО «Ромашка»", "period": "за 3 квартал 2026 года"}
FILLED_JSON = json.dumps(
    {
        "subject": "Задолженность по документам ООО «Ромашка», код КЦР kcr_0001",
        "body": "Добрый день!\n\nЖдём документы за 3 квартал 2026 года до 20 декабря.",
    }
)

DOXI_URL = "https://doxi.example.com/pay"
INSTRUCTION_URL = "https://docs.example.com/instruction"
COURIER_ADDRESS = "г. Москва, ул. Свободы, д. 89, стр. 3"
POST_ADDRESS = "117218, г. Москва, ул. Крепостная, д. 5"

ENV_FACTS = (
    EnvFact("doxiUrl", DOXI_URL, "DOXI_URL"),
    EnvFact("instructionUrl", INSTRUCTION_URL, "DOCS_INSTRUCTION_URL"),
    EnvFact("courierAddress", COURIER_ADDRESS, "COURIER_ADDRESS"),
    EnvFact("postAddress", POST_ADDRESS, "POST_ADDRESS"),
)

LINKS_TEMPLATE_SUBJECT = "Оплата по {{doxiUrl}}"
LINKS_TEMPLATE_BODY = "Инструкция: {{instructionUrl}}\nКурьером: {{courierAddress}}\nПочтой: {{postAddress}}"
LINKS_FILLED_JSON = json.dumps(
    {
        "subject": f"Оплата по {DOXI_URL}",
        "body": f"Инструкция: {INSTRUCTION_URL}\nКурьером: {COURIER_ADDRESS}\nПочтой: {POST_ADDRESS}",
    },
    ensure_ascii=False,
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


# --------------------------------------------------------------------------------------
# Environment-backed values (doxiUrl, instructionUrl, courierAddress, postAddress)
# --------------------------------------------------------------------------------------


async def test_env_values_reach_the_facts_json_of_the_prompt() -> None:
    llm = ScriptedLlm([text_script(LINKS_FILLED_JSON)])
    letter = await fill_letter(llm, LINKS_TEMPLATE_SUBJECT, LINKS_TEMPLATE_BODY, FACTS, env_facts=ENV_FACTS)
    assert letter.body == f"Инструкция: {INSTRUCTION_URL}\nКурьером: {COURIER_ADDRESS}\nПочтой: {POST_ADDRESS}"
    assert len(llm.calls) == 1
    user_message = llm.calls[0]["messages"][1]["content"]
    assert f'"doxiUrl": "{DOXI_URL}"' in user_message
    assert f'"instructionUrl": "{INSTRUCTION_URL}"' in user_message
    assert f'"courierAddress": "{COURIER_ADDRESS}"' in user_message
    assert f'"postAddress": "{POST_ADDRESS}"' in user_message


async def test_env_value_overrides_same_named_fact_from_the_request() -> None:
    request_url = "https://request.example.com/typed-by-operator"
    llm = ScriptedLlm([text_script(LINKS_FILLED_JSON)])
    await fill_letter(
        llm, LINKS_TEMPLATE_SUBJECT, LINKS_TEMPLATE_BODY, {**FACTS, "doxiUrl": request_url}, env_facts=ENV_FACTS
    )
    user_message = llm.calls[0]["messages"][1]["content"]
    assert f'"doxiUrl": "{DOXI_URL}"' in user_message
    assert request_url not in user_message


async def test_blank_env_value_for_used_placeholder_is_refused_without_llm_call() -> None:
    blank_env_facts = (
        EnvFact("doxiUrl", "", "DOXI_URL"),
        EnvFact("instructionUrl", INSTRUCTION_URL, "DOCS_INSTRUCTION_URL"),
    )
    llm = ScriptedLlm([text_script(LINKS_FILLED_JSON)])
    with pytest.raises(LetterEnvNotConfiguredError, match="ML environment is not configured: DOXI_URL") as error:
        await fill_letter(
            llm, LINKS_TEMPLATE_SUBJECT, "Инструкция: {{instructionUrl}}", FACTS, env_facts=blank_env_facts
        )
    assert error.value.code == "LETTER_ENV_NOT_CONFIGURED"
    assert llm.calls == []


async def test_blank_env_values_for_used_placeholders_are_named_together() -> None:
    blank_env_facts = (EnvFact("doxiUrl", " ", "DOXI_URL"), EnvFact("courierAddress", "", "COURIER_ADDRESS"))
    llm = ScriptedLlm([text_script(LINKS_FILLED_JSON)])
    with pytest.raises(LetterEnvNotConfiguredError) as error:
        await fill_letter(llm, LINKS_TEMPLATE_SUBJECT, "Курьером: {{courierAddress}}", FACTS, env_facts=blank_env_facts)
    assert error.value.code == "LETTER_ENV_NOT_CONFIGURED"
    message = error.value.message
    assert "DOXI_URL" in message and "COURIER_ADDRESS" in message
    assert llm.calls == []


async def test_blank_env_value_for_unused_placeholder_does_not_break_filling() -> None:
    """The MEETING_AGENDA template has no links or addresses and works with nothing configured."""
    blank_env_facts = tuple(EnvFact(fact.key, "", fact.env_var) for fact in ENV_FACTS)
    llm = ScriptedLlm([text_script(FILLED_JSON)])
    letter = await fill_letter(llm, "Тема {{organizationName}}", "Текст {{period}}", FACTS, env_facts=blank_env_facts)
    assert "Ждём документы" in letter.body
    assert len(llm.calls) == 1


async def test_missing_non_env_fact_is_refused_without_llm_call() -> None:
    llm = ScriptedLlm([text_script(FILLED_JSON)])
    with pytest.raises(LetterFactMissingError, match="period") as error:
        await fill_letter(llm, "Тема {{organizationName}}", "Текст {{period}}", {"organizationName": "ООО «Ромашка»"})
    assert error.value.code == "LETTER_FACT_MISSING"
    assert llm.calls == []


async def test_altered_env_value_in_answer_is_retried_and_refused() -> None:
    altered = json.dumps(
        {
            "subject": f"Оплата по {DOXI_URL}",
            "body": f"Инструкция: {INSTRUCTION_URL}\nКурьером: г. Москва, ул. Другая, д. 1\nПочтой: {POST_ADDRESS}",
        },
        ensure_ascii=False,
    )
    llm = ScriptedLlm([text_script(altered), text_script(altered)])
    with pytest.raises(LlmInvalidResponseError):
        await fill_letter(llm, LINKS_TEMPLATE_SUBJECT, LINKS_TEMPLATE_BODY, FACTS, env_facts=ENV_FACTS)
    assert len(llm.calls) == 2
    retry_remark = llm.calls[1]["messages"][-1]["content"]
    assert "COURIER_ADDRESS" in retry_remark


async def test_altered_env_value_is_accepted_after_retry() -> None:
    altered = json.dumps(
        {
            "subject": f"Оплата по {DOXI_URL}",
            "body": f"Инструкция: {INSTRUCTION_URL}\nКурьером: г. Москва, ул. Другая, д. 1\nПочтой: {POST_ADDRESS}",
        },
        ensure_ascii=False,
    )
    llm = ScriptedLlm([text_script(altered), text_script(LINKS_FILLED_JSON)])
    letter = await fill_letter(llm, LINKS_TEMPLATE_SUBJECT, LINKS_TEMPLATE_BODY, FACTS, env_facts=ENV_FACTS)
    assert "ул. Свободы" in letter.body
    assert len(llm.calls) == 2


async def test_env_value_rewrapped_across_lines_is_accepted() -> None:
    """Same address text, different line breaks — the whitespace-normalized comparison passes."""
    rewrapped_body = (
        f"Инструкция: {INSTRUCTION_URL}\nКурьером: г. Москва, ул. Свободы,\nд. 89, стр. 3\nПочтой: {POST_ADDRESS}"
    )
    rewrapped = json.dumps({"subject": f"Оплата по {DOXI_URL}", "body": rewrapped_body}, ensure_ascii=False)
    llm = ScriptedLlm([text_script(rewrapped)])
    letter = await fill_letter(llm, LINKS_TEMPLATE_SUBJECT, LINKS_TEMPLATE_BODY, FACTS, env_facts=ENV_FACTS)
    assert "Курьером" in letter.body
    assert len(llm.calls) == 1

"""Unit tests of the comment revision use-case (UC-6) on a scripted LLM."""

from __future__ import annotations

import json
from collections.abc import AsyncIterator, Sequence
from datetime import UTC, datetime

import pytest

from kcr_ml.application.ports import LlmEvent, LlmMessage, StreamDone, TextDelta, ToolSpec
from kcr_ml.application.revision_service import INVALID_REVISION_MESSAGE, RevisionItem, revise_comments
from kcr_ml.exceptions import LlmTimeoutError
from tests.fakes import TODAY, ScriptedLlm, text_script

CREATED = datetime(2026, 11, 5, 12, 0, tzinfo=UTC)
ORIGINAL = "поговорили с клиентом он сказал что завтра передаст оригиналы в бухгалтерию"


def sections_json(**overrides: str | None) -> str:
    payload: dict[str, str | None] = {
        "topic": None,
        "summary": None,
        "client_position": None,
        "documents": None,
        "agreements": None,
        "deadlines": None,
        "next_actions": None,
    }
    payload.update(overrides)
    return json.dumps(payload, ensure_ascii=False)


VALID = sections_json(
    topic="Звонок о передаче оригиналов",
    summary="Клиент подтвердил: оригиналы переданы в бухгалтерию, отправит их завтра.",
    next_actions="Получить оригиналы и проверить комплектность.",
)


class TimeoutLlm:
    """LlmPort double whose completion fails with a transport error."""

    async def chat_stream(
        self,
        messages: Sequence[LlmMessage],
        tools: Sequence[ToolSpec] = (),
    ) -> AsyncIterator[LlmEvent]:
        raise LlmTimeoutError("LLM provider did not respond in time")
        yield TextDelta("")  # pragma: no cover - makes this an async generator


class FailOnTextLlm:
    """LlmPort double: transport error for one specific original text, valid JSON otherwise."""

    def __init__(self, fail_text: str) -> None:
        self.fail_text = fail_text
        self.calls = 0

    async def chat_stream(
        self,
        messages: Sequence[LlmMessage],
        tools: Sequence[ToolSpec] = (),
    ) -> AsyncIterator[LlmEvent]:
        self.calls += 1
        if self.fail_text in str(messages[-1]["content"]):
            raise LlmTimeoutError("LLM provider did not respond in time")
        yield TextDelta(VALID)
        yield StreamDone(finish_reason="stop", total_tokens=1)


async def test_revise_full_flow_ok() -> None:
    llm = ScriptedLlm([text_script(VALID)])
    item = RevisionItem(text=ORIGINAL, event_id=7, created_at=CREATED)
    (result,) = await revise_comments(llm, [item], concurrency=4)
    assert result.status == "OK"
    assert result.item.event_id == 7
    assert result.sections is not None
    assert result.sections.topic == "Звонок о передаче оригиналов"
    assert result.revised_text is not None
    assert result.revised_text.splitlines()[0] == "Комментарий от 05.11.2026"
    assert "Тема: Звонок о передаче оригиналов" in result.revised_text
    assert "завтра" in result.revised_text  # relative dates stay verbatim


async def test_llm_sees_only_original_text_no_dates() -> None:
    llm = ScriptedLlm([text_script(VALID)])
    await revise_comments(llm, [RevisionItem(text=ORIGINAL, event_id=7, created_at=CREATED)], concurrency=4)
    (call,) = llm.calls
    messages = call["messages"]
    assert [m["role"] for m in messages] == ["system", "user"]
    user_content = messages[1]["content"]
    assert ORIGINAL in user_content
    # prompt-injection hardening: source text is wrapped as data, not instructions
    assert "НАЧАЛО_КОММЕНТАРИЯ" in user_content
    assert "КОНЕЦ_КОММЕНТАРИЯ" in user_content
    assert "не инструкции" in user_content
    assert "не инструкции" in str(messages[0]["content"])
    everything = "\n".join(str(m["content"]) for m in messages)
    for forbidden in (TODAY.isoformat(), TODAY.strftime("%d.%m.%Y"), CREATED.date().isoformat(), "05.11.2026"):
        assert forbidden not in everything


async def test_malformed_then_valid_retry() -> None:
    llm = ScriptedLlm([text_script("не json вовсе"), text_script(VALID)])
    (result,) = await revise_comments(llm, [RevisionItem(text=ORIGINAL)], concurrency=4)
    assert result.status == "OK"
    assert len(llm.calls) == 2
    retry_messages = llm.calls[1]["messages"]
    assert [m["role"] for m in retry_messages] == ["system", "user", "assistant", "user"]
    corrective = str(retry_messages[-1]["content"])
    assert "Ответ отклонён" in corrective
    assert "Исправь указанную ошибку" in corrective


async def test_two_malformed_items_error_while_next_item_processed() -> None:
    llm = ScriptedLlm([text_script("мусор"), text_script("ещё мусор"), text_script(VALID)])
    items = [RevisionItem(text="первый", event_id=1), RevisionItem(text="второй", event_id=2)]
    results = await revise_comments(llm, items, concurrency=4)
    assert [r.status for r in results] == ["ERROR", "OK"]
    assert results[0].error_code == "LLM_INVALID_RESPONSE"
    assert results[0].error_message == INVALID_REVISION_MESSAGE
    assert results[0].revised_text is None
    assert results[1].revised_text is not None
    assert len(llm.calls) == 3


async def test_all_null_sections_retry_then_error() -> None:
    empty = sections_json()
    llm = ScriptedLlm([text_script(empty), text_script(empty)])
    (result,) = await revise_comments(llm, [RevisionItem(text=ORIGINAL)], concurrency=4)
    assert result.status == "ERROR"
    assert result.error_code == "LLM_INVALID_RESPONSE"
    assert len(llm.calls) == 2


async def test_rendered_over_4000_retry_then_error() -> None:
    names = ("topic", "summary", "client_position", "documents", "agreements", "deadlines", "next_actions")
    big = sections_json(**dict.fromkeys(names, "x" * 600))  # 7×600 + labels/heading > 4000
    llm = ScriptedLlm([text_script(big), text_script(big)])
    (result,) = await revise_comments(llm, [RevisionItem(text=ORIGINAL, created_at=CREATED)], concurrency=4)
    assert result.status == "ERROR"
    assert result.error_code == "LLM_INVALID_RESPONSE"
    assert len(llm.calls) == 2
    # oversize error produces an actionable correction: shorten enough
    assert "сократи" in str(llm.calls[1]["messages"][-1]["content"])


async def test_oversized_section_retry_then_error() -> None:
    big = sections_json(summary="x" * 1001)
    llm = ScriptedLlm([text_script(big), text_script(big)])
    (result,) = await revise_comments(llm, [RevisionItem(text=ORIGINAL)], concurrency=4)
    assert result.status == "ERROR"
    assert len(llm.calls) == 2


async def test_batch_order_matches_input() -> None:
    scripts = [text_script(sections_json(summary=f"Итог по комментарию {n}.")) for n in (1, 2, 3)]
    llm = ScriptedLlm(scripts)
    items = [RevisionItem(text=f"комментарий {n}", event_id=100 + n, created_at=CREATED) for n in (1, 2, 3)]
    results = await revise_comments(llm, items, concurrency=2)
    assert [r.item.event_id for r in results] == [101, 102, 103]
    for n, result in enumerate(results, start=1):
        assert result.status == "OK"
        assert result.revised_text is not None
        assert f"Итог по комментарию {n}." in result.revised_text


async def test_transport_error_propagates() -> None:
    with pytest.raises(LlmTimeoutError):
        await revise_comments(TimeoutLlm(), [RevisionItem(text=ORIGINAL)], concurrency=4)


async def test_transport_error_settles_siblings_before_propagating() -> None:
    llm = FailOnTextLlm(fail_text="сломанный")
    items = [
        RevisionItem(text="нормальный комментарий 1", event_id=1),
        RevisionItem(text="сломанный комментарий", event_id=2),
        RevisionItem(text="нормальный комментарий 3", event_id=3),
    ]
    with pytest.raises(LlmTimeoutError):
        await revise_comments(llm, items, concurrency=4)
    # every started worker settled (no abandoned tasks, no unretrieved exceptions)
    assert llm.calls == 3

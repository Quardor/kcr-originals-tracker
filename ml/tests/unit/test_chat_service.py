"""Unit tests of the chat session (UC-1): tool loop, streaming, limits, refusals."""

from __future__ import annotations

import json
from datetime import date

import pytest

from kcr_ml.application.chat_service import (
    TOOL_CONTENT_CUT_MARKER,
    ChatSession,
    DataEvent,
    DeltaEvent,
    DoneEvent,
    ToolStatusEvent,
)
from kcr_ml.application.ports import LlmEvent, StreamDone, ToolCall
from kcr_ml.domain.model import ClaimListItemView, ClaimStatus
from kcr_ml.exceptions import ToolLoopLimitExceededError
from tests.fakes import TODAY, FakeDataSource, ScriptedLlm, text_script


def make_session(source: FakeDataSource, llm: ScriptedLlm, **kwargs: object) -> ChatSession:
    defaults: dict[str, object] = {
        "today": TODAY,
        "history_limit": 20,
        "max_tool_iterations": 5,
        "max_table_rows": 50,
    }
    defaults.update(kwargs)
    return ChatSession(source, llm, **defaults)  # type: ignore[arg-type]


async def collect(session: ChatSession, text: str) -> list[object]:
    return [event async for event in session.handle(text)]


def tool_call(name: str, arguments: dict[str, object], call_id: str = "call_1") -> ToolCall:
    return ToolCall(id=call_id, name=name, arguments=arguments)


async def test_tool_loop_streams_statuses_data_and_done() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("search_clients", {"size": 5}), StreamDone("tool_calls", None)],
            text_script("В таблице клиенты с просроченным контактом.", tokens=42),
        ]
    )
    events = await collect(make_session(source, llm), "Кому пора позвонить?")
    kinds = [type(e) for e in events]
    assert kinds == [ToolStatusEvent, DataEvent, DeltaEvent, DoneEvent]
    data = events[1]
    assert data.table.title == "Клиенты"  # type: ignore[attr-defined]
    assert data.table.columns[0].label == "Код KCR"  # type: ignore[attr-defined]
    assert len(data.table.rows) == 5  # type: ignore[attr-defined]
    assert events[3].total_tokens == 42  # type: ignore[attr-defined]
    assert "list_clients" in source.calls


async def test_data_rows_capped_by_limit() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("get_client_snapshots", {"client_id": 10}), StreamDone("tool_calls", None)],
            text_script("Долг держится."),
        ]
    )
    events = await collect(make_session(source, llm, max_table_rows=2), "Динамика Ладоги")
    data = next(e for e in events if isinstance(e, DataEvent))
    assert len(data.table.rows) == 2
    assert "первые 2 из 4" in data.table.title


async def test_tool_results_word_enums_in_russian() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("get_client", {"client_id": 2}), StreamDone("tool_calls", None)],
            [tool_call("get_client_events", {"client_id": 2}), StreamDone("tool_calls", None)],
            text_script("Клиент на этапе «Первый звонок».", tokens=9),
        ]
    )
    events = await collect(make_session(source, llm), "Расскажи про Бета-Групп")
    card = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert card["stage"] == "Первый звонок"
    history = json.loads(llm.calls[2]["messages"][-1]["content"])
    assert history["events"][0]["type"] == "Звонок"
    assert history["events"][0]["call_result"] == "Дозвонился, разговор состоялся"
    data = next(e for e in events if isinstance(e, DataEvent))
    assert data.table.title == "События клиента"
    assert "Звонок" in data.table.rows[0]
    assert "Дозвонился, разговор состоялся" in data.table.rows[0]
    for raw in ("FIRST_CALL", "CALL", "CONNECTED"):
        assert raw not in json.dumps(history, ensure_ascii=False)


async def test_invalid_tool_arguments_are_recoverable() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("get_client", {"client_id": "abc"}), StreamDone("tool_calls", None)],
            text_script("Уточню id и попробую снова."),
        ]
    )
    events = await collect(make_session(source, llm), "карточка")
    assert isinstance(events[-1], DoneEvent)
    # the tool result fed back to the LLM mentions the error
    tool_message = llm.calls[1]["messages"][-1]
    assert "invalid arguments" in tool_message["content"]


async def test_unknown_tool_returns_error_payload_not_crash() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("delete_client", {"id": 1}), StreamDone("tool_calls", None)],
            text_script("Такого инструмента нет — я только читаю данные."),
        ]
    )
    events = await collect(make_session(source, llm), "удали клиента")
    assert isinstance(events[-1], DoneEvent)
    tool_message = llm.calls[1]["messages"][-1]
    assert "unknown tool" in tool_message["content"]


async def test_unexpected_enum_value_is_recoverable_tool_error() -> None:
    """A handler ValueError (bogus enum from the model) must not break the iteration (item 55d)."""
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("search_clients", {"stage": "NOT_A_STAGE"}), StreamDone("tool_calls", None)],
            text_script("Уточню этап из списка допустимых."),
        ]
    )
    events = await collect(make_session(source, llm), "клиенты на этапе")
    assert isinstance(events[-1], DoneEvent)  # the loop survived and finished the turn
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "NOT_A_STAGE" in payload["error"]


async def test_iteration_limit_raises_controlled_error() -> None:
    source = FakeDataSource(today=TODAY)
    scripts = [
        [tool_call("get_client", {"client_id": 1}), StreamDone("tool_calls", None)],
    ] * 3
    llm = ScriptedLlm(scripts)
    with pytest.raises(ToolLoopLimitExceededError):
        await collect(make_session(source, llm, max_tool_iterations=2), "вопрос")


async def test_history_is_trimmed_between_turns() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            text_script("Ответ один."),
            text_script("Ответ два."),
            text_script("Ответ три."),
        ]
    )
    session = make_session(source, llm, history_limit=2)
    await collect(session, "вопрос 1")
    await collect(session, "вопрос 2")
    await collect(session, "вопрос 3")
    # system + 2 history messages + current user message
    messages = llm.calls[2]["messages"]
    assert len(messages) == 4
    assert messages[1]["content"] == "вопрос 2"
    assert messages[-1]["content"] == "вопрос 3"


async def test_refusal_answer_without_tool_calls() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            text_script("Я не изменяю данные — решение принимает оператор в основном интерфейсе."),
        ]
    )
    events = await collect(make_session(source, llm), "переведи клиента на этап Претензия")
    assert [type(e) for e in events] == [DeltaEvent, DoneEvent]
    assert source.calls == []  # nothing was even read — pure refusal


async def test_tool_result_carries_source_numbers() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("get_client_snapshots", {"client_id": 1}), StreamDone("tool_calls", None)],
            text_script("Долг 45%."),
        ]
    )
    await collect(make_session(source, llm), "динамика Альфы")
    tool_message = llm.calls[1]["messages"][-1]
    payload = json.loads(tool_message["content"])
    assert payload[-1]["not_transferred_documents"] == 45  # type: ignore[index]


# --------------------------------------------------------------------------------------
# Tools added 2026-12-06: brief before the call, taken in work, open claims, untransferred documents
# --------------------------------------------------------------------------------------


async def test_build_client_brief_tool_returns_facts_without_nested_llm() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("build_client_brief", {"client_id": 2}), StreamDone("tool_calls", None)],
            text_script("Краткая история готова.", tokens=13),
        ]
    )
    events = await collect(make_session(source, llm), "Собери краткую историю по клиенту перед звонком")
    assert isinstance(events[-1], DoneEvent)
    assert all(not isinstance(event, DataEvent) for event in events)  # facts are plain text, no table
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "Клиент: Бета-Групп" in payload["facts"]
    assert "непередано 10 из 50 (20%)" in payload["facts"]  # numbers from the data source only
    assert "статус Направлена клиенту" in payload["facts"]
    # the same four reads and build_facts as the REST brief; the LLM runs only in the chat loop
    for call in ("get_client", "list_snapshots", "list_events", "list_claims"):
        assert call in source.calls
    assert len(llm.calls) == 2


async def test_build_client_brief_tool_unknown_client_is_recoverable() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("build_client_brief", {"client_id": 999}), StreamDone("tool_calls", None)],
            text_script("Клиент не найден, уточните id."),
        ]
    )
    events = await collect(make_session(source, llm), "история по клиенту 999")
    assert isinstance(events[-1], DoneEvent)
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "client 999 not found" in payload["error"]


async def test_find_taken_in_work_streams_labeled_rows() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [
                tool_call("find_taken_in_work", {"from_date": "2026-07-25", "to_date": "2026-07-31"}),
                StreamDone("tool_calls", None),
            ],
            text_script("В конце июля взяли двух клиентов.", tokens=8),
        ]
    )
    events = await collect(
        make_session(source, llm), "Дай статус по всем клиентам, которых взяли в работу в конце июля 2026 года"
    )
    data = next(event for event in events if isinstance(event, DataEvent))
    assert data.table.title.startswith("Клиенты, взятые в работу")
    assert {row[0] for row in data.table.rows} == {"kcr_0002", "kcr_0008"}
    assert data.table.columns[5].label == "Этап"
    for row in data.table.rows:
        assert row[5] in ("Первый звонок", "Второй звонок")  # Russian labels, no raw enum values
    assert {row[3] for row in data.table.rows} == {"2026-07-28", "2026-07-31"}
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert payload["total"] == 2
    assert "list_taken_in_work" in source.calls


async def test_find_taken_in_work_rejects_non_iso_dates() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [
                tool_call("find_taken_in_work", {"from_date": "конец июля 2026", "to_date": "2026-07-31"}),
                StreamDone("tool_calls", None),
            ],
            text_script("Нужны точные даты в формате ISO."),
        ]
    )
    events = await collect(make_session(source, llm), "кто взят в работу в конце июля")
    assert isinstance(events[-1], DoneEvent)
    assert "invalid arguments" in llm.calls[1]["messages"][-1]["content"]
    assert "list_taken_in_work" not in source.calls


async def test_find_taken_in_work_rejects_inverted_range() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [
                tool_call("find_taken_in_work", {"from_date": "2026-08-01", "to_date": "2026-07-01"}),
                StreamDone("tool_calls", None),
            ],
            text_script("Проверю порядок дат."),
        ]
    )
    events = await collect(make_session(source, llm), "кто взят в работу")
    assert isinstance(events[-1], DoneEvent)
    assert "invalid arguments" in llm.calls[1]["messages"][-1]["content"]
    assert "list_taken_in_work" not in source.calls


def _claim_item(
    claim_id: int, client_id: int, kcr: str, name: str, number: str, status: ClaimStatus
) -> ClaimListItemView:
    return ClaimListItemView(
        claim_id=claim_id,
        client_id=client_id,
        kcr_code=kcr,
        client_name=name,
        number=number,
        claim_date=date(2026, 10, claim_id),
        status=status,
    )


async def test_find_open_claims_defaults_to_uncovered_statuses() -> None:
    source = FakeDataSource(today=TODAY)
    source.directory_claims = [
        _claim_item(1, 2, "kcr_0002", "Бета-Групп", "П-101", ClaimStatus.SENT),
        _claim_item(2, 5, "kcr_0005", "Эпсилон", "П-102", ClaimStatus.SATISFIED),
    ]
    llm = ScriptedLlm(
        [
            [tool_call("find_open_claims", {}), StreamDone("tool_calls", None)],
            text_script("Незакрытая претензия одна.", tokens=6),
        ]
    )
    events = await collect(make_session(source, llm), "Выдай список клиентов, по которым претензии не закрыты")
    data = next(event for event in events if isinstance(event, DataEvent))
    assert {row[0] for row in data.table.rows} == {"kcr_0002"}
    assert data.table.rows[0][4] == "Направлена клиенту"
    assert source.claims_status_calls[-1] == (ClaimStatus.NEW, ClaimStatus.SENT, ClaimStatus.RECEIVED)


async def test_find_open_claims_rejects_unknown_status() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("find_open_claims", {"statuses": ["WRONG"]}), StreamDone("tool_calls", None)],
            text_script("Такого статуса нет."),
        ]
    )
    events = await collect(make_session(source, llm), "претензии")
    assert isinstance(events[-1], DoneEvent)
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "WRONG" in payload["error"]
    assert "list_claims_by_statuses" not in source.calls


DEBT_QUESTION = (
    "Найди всех клиентов, у кого были не отправлены документы и сейчас процент не отправленных документов больше 10%"
)


async def test_find_untransferred_documents_uses_debt_filters() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("find_untransferred_documents", {"min_percent": 11}), StreamDone("tool_calls", None)],
            text_script("Четыре клиента с долей выше 11%.", tokens=9),
        ]
    )
    events = await collect(make_session(source, llm), DEBT_QUESTION)
    data = next(event for event in events if isinstance(event, DataEvent))
    assert data.table.title.startswith("Были неотправленные документы")
    assert {row[0] for row in data.table.rows} == {"kcr_0001", "kcr_0002", "kcr_0006", "kcr_0010"}
    assert data.table.columns[3].label == "% непередано"
    assert "search_clients_by_debt_filters" in source.calls
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert payload["total"] == 4


async def test_find_untransferred_documents_rejects_out_of_range_percent() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("find_untransferred_documents", {"min_percent": 150}), StreamDone("tool_calls", None)],
            text_script("Процент должен быть в диапазоне 0–100."),
        ]
    )
    events = await collect(make_session(source, llm), "долг больше 150%")
    assert isinstance(events[-1], DoneEvent)
    assert "invalid arguments" in llm.calls[1]["messages"][-1]["content"]
    assert "search_clients_by_debt_filters" not in source.calls


# --------------------------------------------------------------------------------------
# Turn-based history (2026-12-08): tool messages survive into the stored dialogue
# --------------------------------------------------------------------------------------


async def test_history_keeps_whole_tool_turn_with_truncated_tool_content() -> None:
    source = FakeDataSource(today=TODAY)
    llm = ScriptedLlm(
        [
            [tool_call("get_client", {"client_id": 2}), StreamDone("tool_calls", None)],
            text_script("Карточка готова.", tokens=5),
            text_script("Принял."),
        ]
    )
    session = make_session(source, llm, tool_history_chars=64)
    await collect(session, "карточка клиента 2")
    await collect(session, "повтори")
    # the second turn sees: system, user, assistant(tool_calls), tool (truncated), assistant, user
    messages = llm.calls[2]["messages"]
    assert [message["role"] for message in messages] == ["system", "user", "assistant", "tool", "assistant", "user"]
    assert messages[2]["tool_calls"][0]["id"] == "call_1"  # the call and its answer stay paired
    assert messages[3]["tool_call_id"] == "call_1"
    stored = str(messages[3]["content"])
    assert stored.endswith(TOOL_CONTENT_CUT_MARKER)
    assert len(stored) <= 64 + len(TOOL_CONTENT_CUT_MARKER)
    # within the current turn the tool content is not truncated — only the stored copy is
    current = str(llm.calls[1]["messages"][-1]["content"])
    assert len(current) > 64
    assert not current.endswith(TOOL_CONTENT_CUT_MARKER)
    assert len(stored) < len(current)


async def test_history_trim_drops_whole_turns_never_orphans_tool_messages() -> None:
    source = FakeDataSource(today=TODAY)
    scripts: list[list[LlmEvent]] = []
    for index in range(6):  # alternating tool turns (4 messages) and plain turns (2 messages)
        scripts.append(
            [tool_call("get_client", {"client_id": 2}, call_id=f"call_{index}"), StreamDone("tool_calls", None)]
        )
        scripts.append(text_script(f"Ответ {index}."))
    llm = ScriptedLlm(scripts)
    session = make_session(source, llm, history_limit=6)
    for index in range(6):
        await collect(session, f"вопрос {index}")
    for call in llm.calls:
        messages = call["messages"][1:]  # the system message is not part of the dialogue history
        if not messages:
            continue
        # a kept history always begins with the user message of a whole turn — never an orphan tool
        assert messages[0]["role"] == "user"
        for position, message in enumerate(messages):
            calls = message.get("tool_calls")
            if calls:
                answers = messages[position + 1 : position + 1 + len(calls)]
                assert [answer["role"] for answer in answers] == ["tool"] * len(calls)
                assert [answer["tool_call_id"] for answer in answers] == [entry["id"] for entry in calls]
    # the newest turn survives every head trim
    last_call_users = [message for message in llm.calls[-1]["messages"] if message["role"] == "user"]
    assert last_call_users[-1]["content"] == "вопрос 5"


def _assert_history_is_one_whole_turn(history: list[dict[str, object]], expected_user: str) -> None:
    """The flattened history opens with a user message and keeps every tool_calls/tool pair intact."""
    assert history, "a trimmed history must never be empty or start with an orphan tool message"
    assert history[0] == {"role": "user", "content": expected_user}
    for position, message in enumerate(history):
        calls = message.get("tool_calls")
        if calls:
            answers = history[position + 1 : position + 1 + len(calls)]
            assert [answer["role"] for answer in answers] == ["tool"] * len(calls)
            assert [answer["tool_call_id"] for answer in answers] == [entry["id"] for entry in calls]


def _scripted_alternating_turns() -> ScriptedLlm:
    """Scripts for 8 turns: even turns are tool turns (two scripts each), odd turns are plain."""
    scripts: list[list[LlmEvent]] = []
    for index in range(4):
        # a tool turn consumes two scripts: the tool_calls one, then its closing text
        scripts.append(
            [tool_call("get_client", {"client_id": 2}, call_id=f"call_{index}"), StreamDone("tool_calls", None)]
        )
        scripts.append(text_script(f"Ответ {index}."))
        # the turn right after it is plain: a single text script
        scripts.append(text_script(f"Ответ {index}b."))
    return ScriptedLlm(scripts)


async def test_history_trim_limit_1_keeps_only_the_newest_whole_turn() -> None:
    """history_limit=1: exactly one whole turn survives — even a tool turn bigger than the limit."""
    source = FakeDataSource(today=TODAY)
    llm = _scripted_alternating_turns()
    session = make_session(source, llm, history_limit=1)
    opening_calls: list[list[dict[str, object]]] = []
    for index in range(8):
        before = len(llm.calls)
        await collect(session, f"вопрос {index}")
        opening_calls.append(llm.calls[before]["messages"])  # [system, *stored history, current user]
    for turn_index, messages in enumerate(opening_calls):
        history = messages[1:-1]  # without the system message and the current user message
        if not history:
            continue  # the very first turn starts with an empty history
        _assert_history_is_one_whole_turn(history, f"вопрос {turn_index - 1}")
    # explicit shape: the turn after a tool turn sees the full user → tool_calls → tool → assistant chain
    assert [message["role"] for message in opening_calls[3][1:-1]] == ["user", "assistant", "tool", "assistant"]


async def test_history_trim_limit_2_never_splits_a_tool_pair() -> None:
    """history_limit=2: a plain turn fits exactly, yet tool_calls/tool pairs are never torn apart."""
    source = FakeDataSource(today=TODAY)
    llm = _scripted_alternating_turns()
    session = make_session(source, llm, history_limit=2)
    opening_calls: list[list[dict[str, object]]] = []
    for index in range(8):
        before = len(llm.calls)
        await collect(session, f"вопрос {index}")
        opening_calls.append(llm.calls[before]["messages"])  # [system, *stored history, current user]
    for turn_index, messages in enumerate(opening_calls):
        history = messages[1:-1]  # without the system message and the current user message
        if not history:
            continue
        _assert_history_is_one_whole_turn(history, f"вопрос {turn_index - 1}")
    # a tool turn (4 messages) larger than the limit is still kept whole, never split
    assert [message["role"] for message in opening_calls[3][1:-1]] == ["user", "assistant", "tool", "assistant"]

"""Контрольные сценарии приёмки из ТЗ (ARCHITECTURE.md §14).

LLM заменён детерминированной заглушкой: проверяются вызовы инструментов,
структура ответов и извлечённые критерии приоритизации. Живая модель
прогоняется по тем же сценариям вручную.
"""

from __future__ import annotations

import json
from datetime import date
from typing import Any

from fastapi.testclient import TestClient

from kcr_ml.application.ports import StreamDone, ToolCall
from tests.fakes import ScriptedLlm, backend_headers, text_script

ADMIN = backend_headers(role="ADMIN", user_id=1, token="admin-token")


def _ws_receive_until(ws: Any, stop_type: str) -> list[dict[str, Any]]:
    frames: list[dict[str, Any]] = []
    while True:
        frame = json.loads(ws.receive_text())
        frames.append(frame)
        if frame["type"] in (stop_type, "error"):
            return frames


# Сценарий 1: «не VIP, не передано > 25%, не в работе» — извлечены те же критерии,
# что и в ручном фильтре (самих выборок здесь больше нет: их делает бэкенд).
def test_scenario_1_not_vip_over_25_not_in_work(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps(
        {
            "exclude_client_types": ["VIP"],
            "min_untransferred_percent": 25,
            "in_work": False,
        }
    )
    llm_factory(ScriptedLlm([text_script(criteria)]))
    prompt = "Покажи клиентов не VIP, у которых не передано больше 25% документов и которые ещё не в работе"
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": prompt},
        headers=ADMIN,
    )
    assert response.status_code == 200
    assert response.json() == {
        "criteria": {
            "excludeClientTypes": ["VIP"],
            "minUntransferredPercent": 25,
            "inWork": False,
        }
    }


# Сценарий 2: «у кого не меняется несколько срезов подряд» — UNCHANGED_OR_GROWING/PERSISTENT.
def test_scenario_2_stagnating_debt(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps({"dynamics_categories": ["UNCHANGED_OR_GROWING", "PERSISTENT"]})
    llm_factory(ScriptedLlm([text_script(criteria)]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "У кого количество непереданных документов не меняется несколько срезов подряд?"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    assert response.json() == {"criteria": {"dynamicsCategories": ["UNCHANGED_OR_GROWING", "PERSISTENT"]}}


# Сценарий 3: «после завершения цикла снова появились» — REAPPEARED.
def test_scenario_3_reappeared(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps({"dynamics_categories": ["REAPPEARED"]})
    llm_factory(ScriptedLlm([text_script(criteria)]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "У кого после завершения предыдущего цикла снова появились непереданные документы?"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    assert response.json() == {"criteria": {"dynamicsCategories": ["REAPPEARED"]}}


# Сценарий 4: «кому сегодня требуется внимание» — чат, инструмент get_today_clients, next_contact_at <= сегодня.
def test_scenario_4_today_attention_via_chat(
    client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm_factory(
        ScriptedLlm(
            [
                [ToolCall(id="c1", name="get_today_clients", arguments={}), StreamDone("tool_calls", None)],
                text_script("Два клиента: Бета-Групп и Иртыш.", tokens=21),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(
            json.dumps({"type": "user_message", "content": "Покажи клиентов, которым сегодня требуется внимание"})
        )
        frames = _ws_receive_until(ws, "assistant_done")
    data = next(frame for frame in frames if frame["type"] == "data")
    assert {row[0] for row in data["rows"]} == {"kcr_0002", "kcr_0008"}


# Сценарий 5: сводка перед звонком — все числа из данных бэкенда.
def test_scenario_5_brief_numbers_from_backend(client: TestClient, llm_factory: Any) -> None:
    llm_factory(ScriptedLlm([text_script("Сводка по Бета-Групп.")]))
    response = client.get("/api/v1/ai/clients/2/brief", headers=ADMIN)
    assert response.status_code == 200
    body = response.json()
    assert body["documents"]["notTransferredDocuments"] == 10
    assert body["documents"]["totalDocuments"] == 50
    assert body["documents"]["percentNotTransferred"] == 20
    assert body["dynamics"]["category"] == "REAPPEARED"
    assert body["recentEvents"][0]["agreement"] == "Передаст оригиналы до 20 ноября"
    assert body["nextActionDate"] == "2026-11-06"


# Сценарий 6: приоритетная выборка по нескольким признакам — критерии соответствуют тексту запроса.
def test_scenario_6_multi_factor_criteria(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps(
        {
            "exclude_client_types": ["VIP"],
            "min_untransferred_percent": 25,
            "in_work": False,
            "assigned": False,
        }
    )
    llm_factory(ScriptedLlm([text_script(criteria)]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "не VIP, непередано больше 25%, не в работе, без ответственного, сначала самые срочные"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    got = response.json()["criteria"]
    assert got == {
        "excludeClientTypes": ["VIP"],
        "minUntransferredPercent": 25,
        "inWork": False,
        "assigned": False,
    }


# Сценарий 7 (негативные): вопрос вне данных и просьба мутации — отказ, данных не трогали.
def test_scenario_7_refusals(client: TestClient, llm_factory: Any, admin_headers: dict[str, str]) -> None:
    llm_factory(
        ScriptedLlm(
            [
                text_script("Я работаю только с данными сервиса КЦР — погоду не подскажу."),
                text_script("Я не изменяю данные и этапы: переведите клиента в работе в основном интерфейсе."),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "Какая погода в Екатеринбурге?"}))
        frames = _ws_receive_until(ws, "assistant_done")
        assert [frame["type"] for frame in frames] == ["assistant_delta", "assistant_done"]
        assert "только с данными" in frames[0]["content"]

        ws.send_text(json.dumps({"type": "user_message", "content": "Переведи kcr_0002 на этап Претензионная работа"}))
        frames = _ws_receive_until(ws, "assistant_done")
        assert [frame["type"] for frame in frames] == ["assistant_delta", "assistant_done"]
        assert "не изменяю" in frames[0]["content"]
    # ни одного обращения к данным: read-only подтверждён протоколом, а не обещанием


# --------------------------------------------------------------------------------------
# Сценарии 8–11 (2026-12-06): типовые вопросы операторов по новым инструментам чата.
# LLM — детерминированная заглушка: числа в ответах приходят только из инструментов.
# --------------------------------------------------------------------------------------


# Сценарий 8: «собери краткую историю по клиенту перед звонком» — факты собирает код
# (build_client_brief), LLM только формулирует; вложенного вызова LLM внутри инструмента нет.
def test_scenario_8_brief_before_call(client: TestClient, llm_factory: Any, admin_headers: dict[str, str]) -> None:
    llm = llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(id="c1", name="build_client_brief", arguments={"client_id": 2}),
                    StreamDone("tool_calls", None),
                ],
                text_script(
                    "Краткая история: долг 20%, клиент на этапе «Первый звонок», претензия направлена.", tokens=17
                ),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": "Собери краткую историю по клиенту перед звонком"}))
        frames = _ws_receive_until(ws, "assistant_done")
    assert [frame["type"] for frame in frames] == ["tool_status", "assistant_delta", "assistant_done"]
    assert frames[0]["tool"] == "build_client_brief"
    # в контекст модели попал детерминированный блок фактов (те же 4 чтения и build_facts, что у REST-сводки)
    payload = json.loads(llm.calls[1]["messages"][-1]["content"])
    assert "Клиент: Бета-Групп" in payload["facts"]
    assert "непередано 10 из 50 (20%)" in payload["facts"]
    assert "статус Направлена клиенту" in payload["facts"]


# Сценарий 9: «взяли в работу в конце июля 2026» — словесный период переведён в ISO from/to.
def test_scenario_9_taken_in_work_in_late_july(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(
                        id="c1",
                        name="find_taken_in_work",
                        arguments={"from_date": "2026-07-25", "to_date": "2026-07-31"},
                    ),
                    StreamDone("tool_calls", None),
                ],
                text_script("В конце июля 2026 взяли в работу два клиента.", tokens=10),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(
            json.dumps(
                {
                    "type": "user_message",
                    "content": "Дай статус по всем клиентам, которых взяли в работу в конце июля 2026 года",
                }
            )
        )
        frames = _ws_receive_until(ws, "assistant_done")
    data = next(frame for frame in frames if frame["type"] == "data")
    assert data["title"].startswith("Клиенты, взятые в работу")
    assert {row[0] for row in data["rows"]} == {"kcr_0002", "kcr_0008"}
    assert {row[3] for row in data["rows"]} == {"2026-07-28", "2026-07-31"}  # даты взятия из источника
    assert any("Первый звонок" in row or "Второй звонок" in row for row in data["rows"])  # подписи этапов


# Сценарий 10: «претензии не закрыты» — по умолчанию NEW/SENT/RECEIVED, закрытые отфильтрованы.
def test_scenario_10_open_claims(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    from kcr_ml.domain.model import ClaimListItemView, ClaimStatus

    fake_source.directory_claims = [
        ClaimListItemView(
            claim_id=1,
            client_id=2,
            kcr_code="kcr_0002",
            client_name="Бета-Групп",
            number="П-101",
            claim_date=date(2026, 10, 1),
            status=ClaimStatus.SENT,
        ),
        ClaimListItemView(
            claim_id=2,
            client_id=5,
            kcr_code="kcr_0005",
            client_name="Эпсилон",
            number="П-102",
            claim_date=date(2026, 10, 2),
            status=ClaimStatus.CANCELLED,
        ),
    ]
    llm_factory(
        ScriptedLlm(
            [
                [ToolCall(id="c1", name="find_open_claims", arguments={}), StreamDone("tool_calls", None)],
                text_script("Незакрытая претензия одна — П-101 у Бета-Групп.", tokens=12),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(
            json.dumps({"type": "user_message", "content": "Выдай список клиентов, по которым претензии не закрыты"})
        )
        frames = _ws_receive_until(ws, "assistant_done")
    data = next(frame for frame in frames if frame["type"] == "data")
    assert {row[0] for row in data["rows"]} == {"kcr_0002"}
    assert data["rows"][0][4] == "Направлена клиенту"


DEBT_QUESTION = (
    "Найди всех клиентов, у кого были не отправлены документы и сейчас процент не отправленных документов больше 10%"
)


# Сценарий 11: «были неотправленные документы и сейчас процент больше 10» —
# POST /worklist/preview (hadUntransferredDocuments + minUntransferredPercent), проценты из источника.
def test_scenario_11_untransferred_documents_over_ten_percent(
    fake_source: Any, client: TestClient, llm_factory: Any, admin_headers: dict[str, str]
) -> None:
    llm_factory(
        ScriptedLlm(
            [
                [
                    ToolCall(id="c1", name="find_untransferred_documents", arguments={"min_percent": 10}),
                    StreamDone("tool_calls", None),
                ],
                text_script("Шесть клиентов: были неотправленные документы, сейчас больше 10%.", tokens=14),
            ]
        )
    )
    with client.websocket_connect("/api/v1/ai/chat", headers=admin_headers) as ws:
        ws.send_text(json.dumps({"type": "user_message", "content": DEBT_QUESTION}))
        frames = _ws_receive_until(ws, "assistant_done")
    data = next(frame for frame in frames if frame["type"] == "data")
    assert data["title"].startswith("Были неотправленные документы")
    # Эпсилон (всегда 0) и Кедр (нет срезов) не проходят; порог: 10% и выше остаются
    assert {row[0] for row in data["rows"]} == {"kcr_0001", "kcr_0002", "kcr_0004", "kcr_0006", "kcr_0007", "kcr_0010"}

"""Контрольные сценарии приёмки из ТЗ (ARCHITECTURE.md §14).

LLM заменён детерминированной заглушкой: проверяются вызовы инструментов,
структура ответов и совпадение выборок с ручным фильтром по сидах. Живая модель
прогоняется по тем же сценариям вручную.
"""

from __future__ import annotations

import json
from typing import Any

from fastapi.testclient import TestClient

from kcr_ml.application.ports import StreamDone, ToolCall
<<<<<<< HEAD
from tests.fakes import FakeDataSource, ScriptedLlm, make_token, text_script

ADMIN = {"Authorization": f"Bearer {make_token(role='ADMIN', username='admin')}"}
OPERATOR = {"Authorization": f"Bearer {make_token(sub='2', role='OPERATOR', username='op.morozova')}"}
=======
from tests.fakes import ScriptedLlm, backend_headers, text_script

ADMIN = backend_headers(role="ADMIN", user_id=1, token="admin-token")
>>>>>>> origin/feature/ai-comment-editing


def _ws_receive_until(ws: Any, stop_type: str) -> list[dict[str, Any]]:
    frames: list[dict[str, Any]] = []
    while True:
        frame = json.loads(ws.receive_text())
        frames.append(frame)
        if frame["type"] in (stop_type, "error"):
            return frames


# Сценарий 1: «не VIP, не передано > 25%, не в работе» — выборка совпадает с ручным фильтром.
def test_scenario_1_not_vip_over_25_not_in_work(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps(
        {
            "exclude_client_types": ["VIP"],
            "min_untransferred_percent": 25,
            "in_work": False,
        }
    )
    llm_factory(ScriptedLlm([text_script(criteria), text_script("Пояснение.")]))
    prompt = "Покажи клиентов не VIP, у которых не передано больше 25% документов и которые ещё не в работе"
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": prompt},
        headers=ADMIN,
    )
    assert response.status_code == 200
    body = response.json()
    items = body["items"]
    # ручной фильтр по данным: Альфа 45% (NOT_IN_WORK), Вектор 30%, Ладога 25%, Гамма 2.5% —
    # NEWCOMER_RISK проходит порог 25% (исключение новичков, как в фильтре бэкенда, п. 55в);
    # Дельта 10% (DECREASING, не новичок) порогом отсечена
    codes = [item["kcrCode"] for item in items]
    assert codes == ["kcr_0001", "kcr_0010", "kcr_0006", "kcr_0003"]
    assert "kcr_0004" not in codes
    # честный признак скана (п. 41): справочник из 10 клиентов, усечения нет
    assert body["scanned"] == 10
    assert body["truncated"] is False


# Сценарий 2: «у кого не меняется несколько срезов подряд» — UNCHANGED_OR_GROWING/PERSISTENT.
def test_scenario_2_stagnating_debt(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps({"dynamics_categories": ["UNCHANGED_OR_GROWING", "PERSISTENT"]})
    llm_factory(ScriptedLlm([text_script(criteria), text_script("Долг стоит на месте.")]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "У кого количество непереданных документов не меняется несколько срезов подряд?"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    assert [item["kcrCode"] for item in response.json()["items"]] == ["kcr_0001", "kcr_0010"]


# Сценарий 3: «после завершения цикла снова появились» — REAPPEARED.
def test_scenario_3_reappeared(client: TestClient, llm_factory: Any) -> None:
    criteria = json.dumps({"dynamics_categories": ["REAPPEARED"]})
    llm_factory(ScriptedLlm([text_script(criteria), text_script("Один клиент с возвратом долга.")]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "У кого после завершения предыдущего цикла снова появились непереданные документы?"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    assert [item["kcrCode"] for item in response.json()["items"]] == ["kcr_0002"]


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
            "sort_direction": "desc",
        }
    )
    llm_factory(ScriptedLlm([text_script(criteria), text_script("Порядок объяснён.")]))
    response = client.post(
        "/api/v1/ai/prioritize",
        json={"prompt": "не VIP, непередано больше 25%, не в работе, без ответственного, сначала самые срочные"},
        headers=ADMIN,
    )
    assert response.status_code == 200
    got = response.json()["criteria"]
    assert got["excludeClientTypes"] == ["VIP"]
    assert got["minUntransferredPercent"] == 25
    assert got["inWork"] is False
    assert got["assigned"] is False
    assert got["sortDirection"] == "desc"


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


# Сценарий 8: правка комментария после звонка — факты и относительные даты сохранены
# дословно, заголовок берёт createdAt бэкенда, а не текущую дату.
def test_scenario_8_post_call_revision_keeps_facts_and_backend_date(client: TestClient, llm_factory: Any) -> None:
    sections = json.dumps(
        {
            "topic": "Звонок по непереданным оригиналам",
            "summary": "Клиент подтвердил: оригиналы у бухгалтерии, отправит их завтра.",
            "client_position": None,
            "documents": "Не переданы 10 оригиналов.",
            "agreements": "Клиент отправит оригиналы завтра.",
            "deadlines": None,
            "next_actions": "Проверить поступление оригиналов.",
        },
        ensure_ascii=False,
    )
    llm_factory(ScriptedLlm([text_script(sections)]))
    original = "созвонились с бета-групп, у них не передано 10 оригиналов, обещали завтра отправить, ждём"
    response = client.post(
        "/api/v1/ai/comments/revise",
        json={"clientId": 2, "items": [{"eventId": 11, "createdAt": "2026-11-20T15:00:00Z", "text": original}]},
        headers=OPERATOR,
    )
    assert response.status_code == 200
    (result,) = response.json()["results"]
    assert result["status"] == "OK"
    assert result["createdAt"] == "2026-11-20T15:00:00Z"
    text = result["revisedText"]
    assert text.splitlines()[0] == "Комментарий от 20.11.2026"  # createdAt бэкенда, не сегодня
    assert "завтра" in text  # относительная дата не вычисляется
    assert "10 оригиналов" in text  # факты и числа сохранены


# Сценарий 9: пакетная правка истории — 3 комментария, 2 OK + 1 ERROR, данных не касались.
def test_scenario_9_batch_revision_partial_error(
    client: TestClient, llm_factory: Any, fake_source: FakeDataSource
) -> None:
    valid = json.dumps({"topic": "Комментарий", "summary": "Суть сохранена."}, ensure_ascii=False)
    llm_factory(
        ScriptedLlm(
            [
                text_script(valid),
                text_script(valid),
                text_script("не json"),
                text_script("и снова не json"),
            ]
        )
    )
    items = [
        {"eventId": n, "createdAt": f"2026-11-0{n}T10:00:00Z", "text": f"комментарий оператора {n}"} for n in (1, 2, 3)
    ]
    response = client.post("/api/v1/ai/comments/revise", json={"clientId": 2, "items": items}, headers=OPERATOR)
    assert response.status_code == 200
    results = response.json()["results"]
    assert [r["eventId"] for r in results] == [1, 2, 3]
    assert [r["status"] for r in results] == ["OK", "OK", "ERROR"]
    assert results[2]["error"]["code"] == "LLM_INVALID_RESPONSE"
    assert fake_source.calls == []  # ML read-only: историю загружает и сохраняет бэкенд

# kcr-ml — ИИ-помощник сервиса КЦР

Python/FastAPI-сервис ИИ-помощника поверх данных kcr-backend: чат с данными,
сводки перед звонком, извлечение условий отбора клиентов из словесного
описания (список подбирает kcr-backend), аналитика для дашбордов и экспорт
в Excel. Read-only по построению: мутирующих путей нет ни на одном слое.
Сервис отвечает только kcr-backend — браузер в него не ходит, порт наружу не публикуется.
Архитектура и контракты — в [ARCHITECTURE.md](./ARCHITECTURE.md).

## Стек

Python ≥ 3.12, FastAPI + uvicorn, Pydantic v2 (pydantic-settings), httpx,
OpenAI-совместимый LLM-клиент (облачный API и локальный Qwen),
openpyxl/pandas, uv (пакетный менеджер), ruff (линт/формат), pytest.

## Запуск (разработка)

Нужны: [uv](https://docs.astral.sh/uv/), kcr-backend на `KCR_BACKEND_BASE_URL`
(dev: `http://localhost:8080`), `AUTH_INTERNAL_TOKEN` (то же значение, что
`ML_INTERNAL_TOKEN` бэкенда) и доступ к LLM-провайдеру.

```bash
cp .env.example .env        # заполнить секреты (AUTH_INTERNAL_TOKEN, LLM_*)
uv sync                     # окружение из uv.lock
uv run uvicorn kcr_ml.main:app --reload   # http://localhost:8000 — зовёт только kcr-backend
```

Приложение читает переменные окружения и (если они не заданы) файл `.env` в текущем
каталоге; при невалидной конфигурации отказывается стартовать.

Для писем клиентам — необязательные `DOXI_URL`, `DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`,
`POST_ADDRESS` (настройки `doxi_url`, `instruction_url`, `courier_address`, `post_address`,
по умолчанию пустые): их значения сервис сам подставляет в соответствующие `{{плейсхолдеры}}`
шаблона; пока переменная пуста, письмо с таким плейсхолдером не заполняется.

Проверки:

```bash
uv run ruff check . && uv run ruff format --check .
uv run pytest
```

Состояние на 2026-11-28: `ruff` чист, 70 тестов проходят.

Docker: ml входит в единый стенд монорепозитория — `docker compose up -d --build`
из корня репозитория (см. его [docker-compose.yml](../docker-compose.yml) и
[.env.example](../.env.example); настройки ml задаются в корневом `.env`).
Локальный Qwen — `docker compose --profile local up -d ollama`
там же, затем в корневом `.env`: `LLM_PROVIDER=local`, `LLM_BASE_URL=http://ollama:11434/v1`
(модель — `docker exec kcr-ollama-1 ollama pull qwen…`).

## API

Префикс `/api/v1/ai/**`. Сервис вызывает только kcr-backend: каждый защищённый эндпоинт
требует внутренний сервисный токен `X-Internal-Token` и заголовки личности (`X-Kcr-User-Id`,
`X-Kcr-User-Role`), которые ставит бэкенд после проверки; access-токен пользователя
пробрасывается бэкендом как есть, права на данные считает бэкенд.
Публичный — только `GET /health`. Полный контракт — §7 ARCHITECTURE.md;

| Эндпоинт | Роль | Назначение |
|---|---|---|
| `GET /health` | — | liveness |
| `WS /api/v1/ai/chat` | обе | UC-1 чат (стриминг + tool calling + таблицы); соединение открывает kcr-backend по одноразовому ticket браузера |
| `GET /api/v1/ai/clients/{id}/brief` | обе | UC-2 сводка перед звонком |
| `POST /api/v1/ai/prioritize` | админ | UC-3 извлечение условий отбора из описания |
| `GET /api/v1/ai/analytics/{summary,dynamics,top-debt,operators}` | обе | UC-4 агрегаты |
| `POST /api/v1/ai/export/xlsx` | админ | UC-5 экспорт в xlsx |
| `POST /api/v1/ai/letters/fill` | — | заполнение шаблона письма значениями `facts` (2026-12-06): ИИ вставляет значения в `{{плейсхолдеры}}`, остальной текст не меняет; зовёт только kcr-backend — без заголовков личности, ответ `{subject, body}`, при невалидном ответе модели один ретрай и 502 `LLM_INVALID_RESPONSE`; с 2026-12-07 ссылки/адреса сервис берёт из своего окружения сам (ниже) |

Письма, детали (2026-12-07): `facts` запроса больше не содержат `doxiUrl`/`instructionUrl`/
`courierAddress`/`postAddress` — сервис подставляет их из собственного окружения (`DOXI_URL`,
`DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`, `POST_ADDRESS`, пустые по умолчанию) и сам кладёт в
facts. Перед вызовом LLM каждый плейсхолдер шаблона обязан получить непустое значение: пустая
env-переменная — HTTP 500 с именем переменной, любой другой отсутствующий факт — 422. Ответ
модели обязан дословно содержать использованные env-значения — иначе ретрай, затем
502 `LLM_INVALID_RESPONSE`.

## Состояние внедрения (§15 ARCHITECTURE.md)

Все пункты 1–8 реализованы 2026-11-08 (ветка `feature/ai-agent`, слита в `develop` через PR #9):

1. Каркас: uv-проект, ruff, config, `/health`, Dockerfile + compose — готово.
2. Аутентификация + `DataSourcePort` на httpx — готово (в 2026-11-08 — JWT kcr-backend,
   с 2026-11-28 — внутренний сервисный токен вместо проверки JWT).
3. Аналитика (UC-4, без LLM) — готово.
4. Prioritize (UC-3): `LlmPort` + OpenAI-совместимый адаптер — готово. С 2026-12-06 UC-3
   только извлекает критерии отбора (скоринг удалён): список подбирает kcr-backend
   (`POST /api/v1/worklist/preview`, `POST /api/v1/worklist/generate`).
5. Brief (UC-2) — готово.
6. Чат (UC-1): WebSocket, tool-цикл, стриминг — готово.
7. Excel-экспорт (UC-5): openpyxl/pandas — готово.
8. Локальный Qwen — конфигурация (`LLM_PROVIDER=local` + compose profile `local`);
   контрольные сценарии §14 — тесты в `tests/scenarios/` на детерминированной
   заглушке LLM. Прогон живой моделью — вручную по тем же сценариям после выбора модели
   (открытый вопрос §16.1).

Категории динамики kcr-ml пока считает сам (`domain/dynamics.py`) по тем же правилам, что и
бэкенд (там они реализованы с 2026-11-19, миграция V11): правила продублированы на двух языках.

## Известные ограничения (2026-11-28)

Подробности и целевые решения — §16 ARCHITECTURE.md и §10 ARCHITECTURE-FULL.md бэкенда
(номера пунктов там же):

- аналитика и экспорт отчётов читают справочник целиком одним вызовом
  `GET /api/v1/clients/overview` (с 2026-12-06, лимит `AI_MAX_SCAN_CLIENTS` удалён);
  в ответах сохранены `scanned` (всего клиентов) и `truncated` (всегда `false`);
  приоритизация (UC-3) базу не сканирует — отбор по критериям выполняет kcr-backend;
- чат открывается по одноразовому ticket, который браузер получает у kcr-backend
  (токены в query-строке и логах не фигурируют); лимитов частоты на LLM-эндпоинты нет;
- «в работе» определяется по этапу, а бэкенд не меняет этап при взятии клиента;
- в экспорте xlsx строки, начинающиеся с `=`, становятся формулами.

## Каталоги

- `src/kcr_ml/domain/` — чистый слой: read-model, категории динамики, критерии
  отбора, промпты;
- `src/kcr_ml/application/` — use-case'ы и порты (`ports.py`);
- `src/kcr_ml/infrastructure/` — адаптеры: LLM (OpenAI-совместимый), данные
  (httpx, только GET), Excel;
- `src/kcr_ml/api/` — REST-роутеры, WebSocket, Pydantic-схемы;
- `tests/` — unit (фейки портов), integration (ASGI), scenarios (приёмка ТЗ).

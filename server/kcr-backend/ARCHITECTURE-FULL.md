# ARCHITECTURE — kcr-backend (полная расшифровка)

Полная расшифровка архитектуры kcr-backend: назначение, стек, структура пакетов, доменная модель,
аутентификация, текущее состояние и история работ (§9), требуемые изменения (§10), разбор ТЗ (§11).
Краткая выжимка §1–§8 — [ARCHITECTURE.md](./ARCHITECTURE.md) (номера разделов в обоих файлах одни);
этот файл открывай, когда нужны детали: поля сущностей, обоснование решений, полный реестр кодов
ошибок, история, открытые пункты, ТЗ. Изменение структуры пакетов, стека или доменной модели
**должно** отражаться в обоих файлах. Оглавление: `grep -n -E '^#{2,3} ' ARCHITECTURE-FULL.md`.

---

## 1. Назначение проекта

**kcr-originals-tracker** — монорепозиторий сервиса контроля передачи оригиналов документов и
коммуникации с клиентами КЦР (KCR Originals Tracker). Обзор монорепозитория — в корневом
[README.md](../../README.md); документация по сервисам — в их каталогах.

`server/kcr-backend` — REST-бэкенд на Spring Boot, единственный владелец данных (PostgreSQL).
Отвечает за:

- аутентификацию и авторизацию (JWT: access- + refresh-токены, роли `ADMIN`/`OPERATOR`);
- хранение пользователей и их ролей, bootstrap первого администратора;
- справочник клиентов (сущность `Client`, код KCR — естественный уникальный ключ) и Excel-импорт
  клиентов и срезов;
- срезы состояния передачи документов по клиентам и расчёт категорий динамики (7 категорий, §11.2);
- операторский цикл: этапы работы, ответственный, единая история клиента, претензии и санкции;
- рабочие списки: «сегодня нужно» и единый закреплённый список на обзвон.

`client/kcr-frontend` — SPA на React (Vite, JavaScript): вход (самостоятельной регистрации нет
с 2026-12-06 — аккаунты выдаёт администратор), справочник клиентов
с фильтрами и пагинацией, карточка клиента (история, события, претензии, срезы, AI-сводка),
ручное создание/правка и Excel-импорт (предпросмотр/применение), «Сегодня», список на обзвон,
админ-панель пользователей (`/admin`), страницы ИИ-помощника. Потребляет `/api/v1/**` только этого бэкенда — AI-запросы включительно.

`ml/` (kcr-ml) — сервис ИИ-помощника на Python/FastAPI: чат по данным, сводка перед звонком,
приоритизация (аналитика и экспорт в xlsx с 2026-12-08 выведены из kcr-ml — это нативные
эндпоинты бэкенда, домен `analytics/`, §3). Строго read-only: читает данные этого бэкенда через
его REST API от имени пользователя. Наружу не опубликован и отвечает только бэкенду: проверяет
внутренний сервисный токен (`app.ml.internal-token` = `AUTH_INTERNAL_TOKEN` kcr-ml), токены
сам не проверяет и не выдаёт, ключ подписи JWT не хранит. Документация —
[ml/ARCHITECTURE.md](../../ml/ARCHITECTURE.md).

Маршрут трафика: браузер → nginx образа фронтенда (один origin) → **весь** `/api/v1/**` в бэкенд.
Аутентификацию, роль и права проверяет бэкенд; эндпоинты `/api/v1/ai/**` (домен `ai/`, §3)
проксируют запрос в kcr-ml и возвращают его ответ пользователю, WebSocket чата — relay;
kcr-ml → бэкенд только GET-запросами с токеном пользователя (используемые эндпоинты
перечислены в §11.4).

## 2. Технологический стек

| Компонент | Технология | Версия |
|---|---|---|
| Язык | Java (toolchain) | 17 |
| Сборка | Gradle, Kotlin DSL | 9.7.1 (wrapper) |
| Framework | Spring Boot | 4.1.1 |
| ORM | Spring Data JPA (Hibernate) | из BOM Boot |
| БД | PostgreSQL | 16 (контейнер `kcr-db-1` compose-стенда, образ `postgres:16-alpine`) |
| Миграции | Flyway (`spring-boot-flyway` + `flyway-database-postgresql`) | из BOM Boot |
| Безопасность | Spring Security (stateless, JWT: проверка access-токенов — resource server, `spring-boot-starter-oauth2-resource-server`) | из BOM Boot |
| JWT | jjwt (api/impl/jackson) — только выдача access-токенов | 0.12.6 |
| Rate limiting | Bucket4j (`bucket4j_jdk17-core`) + Caffeine (кэш бакетов, версия из BOM Boot) | 8.21.0 |
| WebSocket-сервер | Spring WebSocket (`spring-boot-starter-websocket`, servlet Tomcat) — relay чата ИИ (§5) | из BOM Boot |
| HTTP-клиент наружу | RestClient и `java.net.http.WebSocket` поверх одного JDK `HttpClient` — только домен `ai/` (§3) | JDK 17 |
| Валидация | Bean Validation (`spring-boot-starter-validation`; для параметров контроллеров — встроенная method validation, без `@Validated`) | из BOM Boot |
| JSON | Jackson 3 (пакет `tools.jackson.*` — в Boot 4 вместо `com.fasterxml.jackson`) | из BOM Boot |
| Бойлерплейт | Lombok | из BOM Boot |
| Excel-импорт | Apache POI (`poi-ooxml`) | 5.5.1 |
| Тесты | JUnit 5: `spring-boot-starter-webmvc-test` (MockMvc), `-data-jpa-test`, `-security-test`; интеграционные сценарии идут в реальный PostgreSQL (§8); заглушка kcr-ml — MockWebServer (`com.squareup.okhttp3:mockwebserver`) | из BOM Boot; MockWebServer 4.12.0 |
| Контейнер | Docker, multi-stage Dockerfile (temurin `17-jdk-noble` → `17-jre-noble`, non-root) | см. §8 |

Группа: `ru.quard0r`, корневой пакет: `ru.quard0r.kcrbackend`.

## 3. Структура пакетов (package-by-feature)

Домены — feature-пакеты (§11.5; переход завершён 2026-11-08 веткой
`refactor/package-by-feature`): контроллер и сервисы — в корне пакета домена,
`model/`, `repository/`, `dto/` — подпакеты домена; вложенная под-домена
(`clients/events/`) — по той же схеме.

```
ru.quard0r.kcrbackend
├── KcrBackendApplication   — точка входа (@SpringBootApplication)
├── ai/                     — домен «ИИ-помощник» (2026-11-28): AiProxyController —
│                             /api/v1/ai/** (§11.4): whitelist REST-маршрутов kcr-ml
│                             (brief, prioritize) и POST /chat/ticket — аналитика и
│                             export/xlsx удалены из прокси 2026-12-08 (домен analytics/);
│                             неизвестный маршрут — 404 RESOURCE_NOT_FOUND (открытого прокси
│                             нет); AiProxyService — заголовки утверждения личности и маппинг
│                             ошибок; MlServiceClient — RestClient и java.net.http.WebSocket
│                             поверх одного JDK HttpClient; AiChatRelayHandler + AiChatLink —
│                             relay WebSocket-чата (кадр ≤ 64 КБ, idle-таймаут 1 ч);
│                             AiChatHandshakeInterceptor — открывает соединение с kcr-ml
│                             до upgrade, недоступен — отказ handshake 503; ChatTicketService —
│                             одноразовые ticket'ы чата; ChatTicketBearerTokenResolver —
│                             ticket → привязанный access-токен при handshake (§5)
├── analytics/              — домен «аналитика и xlsx-экспорт» (2026-12-08, нативная замена
│                             ml-аналитики и export/xlsx): AnalyticsController —
│                             GET /api/v1/analytics/{summary,dynamics,top-debt,operators}
│                             (обе роли), AnalyticsExportController —
│                             POST /api/v1/analytics/export/xlsx (только ADMIN, тело
│                             {kind: table|analytics_summary|analytics_dynamics|
│                             analytics_top_debt|analytics_operators, title?, table?},
│                             ответ — xlsx-байты, §11.4); AnalyticsService — агрегации
│                             считает Java: категория клиента — категория последнего среза
│                             (DynamicsService), группировка динамики по строке
│                             reportingPeriod, percent-фолбэк как в SnapshotResponse,
│                             «сегодня» — clients/BusinessDateService.today();
│                             AnalyticsExportService + XlsxWriter — книга Apache POI:
│                             листы «Категории динамики», «Этапы работы», «Итоги»,
│                             «Динамика по периодам», «Топ по доле непереданных»,
│                             «Нагрузка операторов», passthrough таблицы, нейтрализация
│                             формульной инъекции; model/ — ExportKind; dto/ — ответы
│                             отчётов, ExportRequest, TablePayload/SheetSpec; контракт
│                             camelCase, generatedAt/scanned/truncated не отдаются
├── auth/                   — домен «аутентификация» (2026-11-08): AuthController —
│                             /api/v1/auth/** (login/refresh/logout — register удалён
│                             2026-12-06, п. 45 §10, §5); AuthService;
│                             RefreshTokenService — ротация refresh-токенов с
│                             reuse-detection, AccountLockoutService — счётчик неудачных
│                             входов и блокировка аккаунта; RefreshTokenCleanupJob —
│                             ежедневная очистка просроченных refresh-токенов (§5);
│                             model/ — RefreshToken; repository/ — RefreshTokenRepository;
│                             dto/ — LoginRequest, RefreshRequest
│                             (нормализация в компакт-конструкторах до Bean Validation,
│                             см. §5), AuthResponse
├── clients/                — домен «клиенты» (feature-пакет §11.5, перенесён 2026-11-08):
│                             ClientController — /api/v1/clients/** (карточки, фильтры,
│                             take/assignment/stage, пагинация валидируется constraint-
│                             аннотациями через PageLimits, п. 28 §10), WorklistController —
│                             /api/v1/worklist/** (today, preview, generate, call-list),
│                             ClientService, WorklistService, BusinessDateService —
│                             «сегодня» по бизнес-зоне `today()` (§7); StagePolicy —
│                             правила смены этапа по ролям (§11.2);
│                             model/ — Client, ClientType, WorkStage, CallListItem, связь
│                             «клиент–тип» (client_client_types, V17);
│                             repository/ — ClientRepository, CallListItemRepository;
│                             dto/ — клиентские request/response, WorklistFilterRequest,
│                             CallListClientResponse, CallListSummaryResponse;
│                             events/ — под-домен «история и претензионная работа». Сущности,
│                             enum'ы и репозитории лежат прямо в пакете, без model/ и
│                             repository/: ClientEvent, Claim, Sanction, enum'ы ClientEventType/
│                             CallResult/ClaimStatus/SanctionStatus, ClientEventRepository,
│                             ClaimRepository, SanctionRepository. Сервисы: ClientEventService
│                             (выдача истории от новых к старым, ручные CALL/LETTER_SENT/
│                             COMMENT, системные записи мутаций через record), ClaimService.
│                             Контроллеры: ClientEventController (/clients/{id}/events),
│                             ClaimController (claims/sanctions, §11.4); dto/ — события и претензии
├── common/                 — общий код без зависимостей от слоёв: EmailNormalizer (email-поля
│                             запросов, §5), KcrCodeNormalizer (канонический вид кода KCR, §4),
│                             UserIdentityNormalizer (username/email — нижний регистр, §5),
│                             PageLimits + дженерик PageResponse (пагинация, §3/§11.4);
│                             validation/ — доменные constraint-аннотации @Inn / @Kpp / @KcrCode
│                             с валидаторами — единый источник правил формата для DTO и
│                             Excel-парсеров (п. 29 §10); error/ — контракт ошибок (§6):
│                             ErrorCode — enum «код, HTTP-статус, сообщение»,
│                             DomainException — единственное доменное исключение,
│                             ErrorResponse — исходящий формат ошибки,
│                             GlobalExceptionHandler — маппинг в ErrorResponse, включая
│                             method-validation параметров и catch-all 500 (п. 32 §10)
├── config/                 — конфигурация Spring (SecurityConfig: security-цепочка, CORS, бины;
│                             JpaAuditingConfig — @CreatedDate, п. 24 §10)
├── imports/                — импорт Excel через сессии загрузок (2026-12-03, feature-пакет
│                             §11.5; `import` — ключевое слово Java): ImportController —
│                             /api/v1/import/clients|snapshots/preview, ImportSessionController
│                             — /api/v1/import/sessions/** (список/карточка/строки/файл,
│                             apply/refresh/discard, §11.4); ImportSessionService — жизненный
│                             цикл сессии: создание-предпросмотр (разбор файла, план и
│                             сохранение сессии, строк и файла в одной транзакции), применение
│                             по id сессии (блокировка строки, проверка статуса и устаревания),
│                             пересчёт, отзыв, список, карточка, файл; ImportRowService —
│                             staging-строки: сериализация/разбор payload, сохранение и
│                             перезапись классификации при пересчёте, сравнение с планом,
│                             счётчики; ClientUpsertService / SnapshotImportService разбиты на
│                             parse / plan (только читает базу) / apply(plan, sessionId,
│                             author) — записывают события IMPORT в историю (§11.2);
│                             ClientExcelParser / SnapshotExcelParser — тонкие адаптеры
│                             реальных выгрузок → командные DTO (§11.6); форматы ИНН/КПП/
│                             кода KCR проверяются общими правилами common/validation;
│                             ExcelCells — чтение ячеек, нормализация заголовков, поиск
│                             колонки кода KCR; ParseResult/ParseIssue; model/ —
│                             ImportSession, ImportSessionFile, ImportRow, enum'ы ImportType/
│                             ImportSessionStatus/ImportRowAction; repository/ —
│                             ImportSessionRepository (PESSIMISTIC_WRITE, @EntityGraph),
│                             ImportSessionFileRepository, ImportRowRepository; dto/ —
│                             командные DTO (ClientUpsertCommand, SnapshotCreateCommand)
│                             и ответы сессий (ImportSessionResponse,
│                             ImportSessionDetailResponse, ImportRowResponse)
├── security/               — JWT-инфраструктура (JwtService — выдача access-токенов,
│                             JwtAuthenticationConverter — валидированный токен →
│                             аутентификация (Caffeine-кэш principal'ов),
│                             CustomUserDetailsService, UserAuthenticationToken,
│                             RestAuthenticationEntryPoint)
│                             + AuthRateLimiter — антибрутфорс-лимитер login (см. §5)
├── snapshots/              — домен «срезы»: DynamicsService — детерминированный расчёт
│                             категорий динамики срезов (§11.2); model/ —
│                             DocumentTransferSnapshot, DynamicsCategory; repository/ —
│                             DocumentTransferSnapshotRepository; dto/ —
│                             SnapshotResponse, ClientDebtInfo
└── users/                  — домен «пользователи» (2026-11-08): UserController —
                              /api/v1/users (справочник для переназначения ответственного
                              и создание учётных записей — POST /api/v1/users,
                              только админ, §11.4); UserService; AdminBootstrap — bootstrap
                              первого администратора и команда --create-admin (§5);
                              model/ — User, Role; repository/ — UserRepository;
                              dto/ — UserResponse
```

Направление зависимостей между пакетами — по фактическому импорту (сверено 2026-11-28).
`common` не импортирует ничего из доменных пакетов; `config` зависит от `security` и `ai`
(регистрация relay-хендлера чата); `users` — только от `common`:

```
ai        → security, common
analytics → clients, snapshots, users, common   (2026-12-08: категории и percent — snapshots,
            справочник и «сегодня» — clients, операторы — users)
auth      → users, security, common
security  → users, common
clients   → snapshots, users, common      (clients.events → clients — тот же домен)
snapshots → clients.model                 (Client: FK, workStartDate/createdAt — правило «новичка»)
imports   → clients (+ clients.events, включая репозитории — ради батчевой записи),
            snapshots, users.model, common
config    → security, ai                  (регистрация WebSocket-хендлера чата)
```

- Контроллер не обращается к репозиториям и не содержит бизнес-логики.
- Сервис не знает о HTTP (никаких HttpStatus/RequestEntity внутри сервисов).
- Репозитории работают только с сущностями; DTO в них не передаются.

Исключения из правил слоёв, которые стоит знать: `clients ↔ snapshots` — цикл на уровне
пакетов (п. 62 §10); `imports` пишет в историю клиента напрямую через `ClientEventRepository`,
а не через `ClientEventService.record` (чтобы сохранять события пакетом, `saveAll`).

Дополнение 2026-12-06 — домен `emails/` (в дерево выше не включён, дополнение идёт после него):
письма клиентам из карточки клиента (SMTP + ИИ-заполнение шаблонов). EmailController —
`GET /api/v1/email-templates` и `/api/v1/clients/{id}/emails/**` (§11.4); EmailService —
составление черновика одной транзакцией (доступ → шаблон по `code` → проверка получателя →
отчётный период из последнего среза клиента → сборка facts → вызов kcr-ml `POST /api/v1/ai/letters/fill` через
`ai/MlServiceClient` с внутренним токеном и заголовками личности → проверка целостности →
сохранение `EmailDraft(PENDING)`), выдача последних 20 черновиков клиента и SMTP-отправка
(`PENDING → SENT`); EmailAccessPolicy — статическая проверка «админ — ok; иначе ответственный
клиента; иначе DomainException» по образцу `clients/StagePolicy` (403
`EMAIL_ACCESS_FORBIDDEN`); LetterIntegrityValidator — гарантия «ИИ не менял письмо» (§4);
MailConfig — бин `JavaMailSenderImpl` только при `app.mail.enabled=true`
(`@ConditionalOnProperty`, UTF-8, аутентификация если username задан); MailSendingService —
`ObjectProvider<JavaMailSender>`, бина
нет → 503 `MAIL_NOT_CONFIGURED`; model/ — EmailTemplate, EmailDraft, EmailDraftStatus;
repository/ — EmailTemplateRepository, EmailDraftRepository; dto/ — EmailTemplatesResponse,
EmailTemplateResponse, EmailExtraResponse, EmailDraftCreateRequest, EmailDraftResponse,
LetterFillMlRequest, LetterFillMlResponse.

Дополнение 2026-12-07 — составление письма без ручных полей, кроме `deadline` CALL_SUMMARY:
`GET /api/v1/email-templates` отдаёт только `templates` (метаданные extras: CALL_MISSED и
MEETING_AGENDA — без ручных полей, CALL_SUMMARY — `deadline` «Срок передачи документов»);
`period` бэкенд берёт сам из последнего среза клиента, `contactFullName` — «Имя Отчество» из
`clients.manager` (§4), а `doxiUrl`/`instructionUrl`/`courierAddress`/`postAddress` бэкенд не
отправляет — их подставляет kcr-ml из собственного окружения (`DOXI_URL`, `DOCS_INSTRUCTION_URL`,
`COURIER_ADDRESS`, `POST_ADDRESS`; §7). Бин `MailDefaults` и свойства `app.mail.defaults.*`
удалены.

Дополнение 2026-12-06 — read-only методы для кросс-клиентских вопросов ИИ-помощника (в дерево
выше не включены, лежат в существующих доменах): `GET /api/v1/clients/taken-in-work` (домен
`clients/`), кросс-клиентский `GET /api/v1/claims` (домен `clients/events/`) и необязательное
Boolean-поле `hadUntransferredDocuments` в `WorklistFilterRequest` (`POST /worklist/preview`,
`/generate`). Всё — чтение: `@PreAuthorize` как у соседних эндпоинтов, без миграций. Контракт и
семантика — §11.4.

Дополнение 2026-12-07 — обзорный эндпоинт справочника для ml-аналитики (в дерево выше включён,
классы в домене `clients/`): `GET /api/v1/clients/overview` — `ClientAnalyticsController` +
`ClientAnalyticsService` в корне пакета, `ClientsOverviewResponse` в `clients/dto/`. С
2026-12-07 — единственный источник справочника для аналитики и экспорта kcr-ml: кап 500 клиентов
снят (п. 41 §10 закрыт), ml-сторона постраничного скана удалена. Контракт и область видимости —
§11.4. (эндпоинт удалён 2026-12-08: аналитика перенесена на нативные эндпоинты бэкенда — домен
`analytics/` выше, потребители исчезли).

## 4. Доменная модель

Раздел описывает реализованные сущности. Все целевые таблицы ТЗ созданы миграциями
`V1`–`V17` (схемы таблиц — в SQL-файлах `src/main/resources/db/migration`); ИИ-помощник реализован
отдельным сервисом `ml/` и своих таблиц в этой БД не имеет.

Первичные ключи — суррогатные `id`. У `clients`, `client_events`, `document_transfer_snapshots`
и `import_row` единственный генератор id — sequence с шагом 50 (`clients_seq`, `client_events_seq`,
`document_transfer_snapshots_seq`; `V12__batch_sequences.sql`, `V13__identity_to_sequences.sql`;
`import_row_seq` — `V14__import_sessions.sql`).
Hibernate берёт у sequence пул id и выдаёт их подряд (`@GeneratedValue(strategy = SEQUENCE)` +
`allocationSize = 50` — это позволяет батчить INSERT при импорте); вставка мимо Hibernate (сырой
INSERT без `id`: `JdbcTemplate`, ручной SQL) получает значение из той же sequence через
`DEFAULT nextval('<таблица>_seq'::regclass)` и не пересекается с пулом ни одного инстанса — каждое
следующее значение sequence выше всех ранее выданных. `V13` сняла с этих колонок свойство IDENTITY
(до него у таблиц было два независимых счётчика, п. 38 §10) и пересинхронизировала счётчики с
`MAX(id)`; `MINVALUE 0` позволяет инициализировать sequence нулём на пустой таблице. Остальные
таблицы — `IDENTITY`.

### User (`users`)
| Поле | Тип | Ограничения |
|---|---|---|
| id | long | PK, IDENTITY |
| username | String | not null; хранится в нижнем регистре (нормализация `common/UserIdentityNormalizer` при записи и поиске), уникальность регистронезависима — функциональный unique-индекс `idx_users_username_lower` по `lower(username)` (`V7__users_case_insensitive_identity.sql`, п. 30 §10) |
| password | String | not null (хеш пароля, формат `{bcrypt}$2a$…`, см. §5) |
| email | String | опционален; как username — нижний регистр + функциональный unique-индекс `idx_users_email_lower` (NULL не конфликтуют) |
| displayName | String | not null; колонка `display_name` varchar(100) (`V16__user_display_name.sql`: nullable → backfill = username → SET NOT NULL — литеральный NOT NULL ADD COLUMN на непустой базе не проходит); публичное имя в интерфейсе и JWT-claim `display_name` (§5), вход — по username |
| role | Role | not null, `@Enumerated(EnumType.STRING)` |
| failedAttempts | int | колонка `failed_attempts`, not null, default 0 — счётчик неудачных попыток входа (антибрутфорс, §5; `V6__user_account_lockout.sql`); инкремент/сброс — атомарные bulk-UPDATE (п. 31 §10) |
| lockedUntil | Instant | колонка `locked_until`, опционален — до этого момента вход запрещён (блокировка после N неудач); null/прошлое — не заблокирован |

### Role (enum)
`ADMIN`, `OPERATOR`. Учётные записи заводит администратор (`POST /api/v1/users`, роль выбирается
при создании, по умолчанию `OPERATOR`); самостоятельная регистрация закрыта (п. 45 §10, 2026-12-06).
В БД роль хранится именем значения (`@Enumerated(EnumType.STRING)`, varchar + CHECK по списку
значений) — порядок значений enum на данные не влияет. Разовая миграция ORDINAL → STRING
(2026-10-25) выполнялась вручную ещё до внедрения Flyway, скрипт не сохранился; с `V1__init.sql`
колонка создаётся сразу как varchar + CHECK.

### RefreshToken (`refresh_tokens`)
| Поле | Тип | Ограничения |
|---|---|---|
| id | long | PK, IDENTITY |
| tokenHash | String | not null, unique; колонка `token_hash` — SHA-256 от сырого UUID |
| user | User | @ManyToOne LAZY, not null |
| expiryDate | Instant | not null |
| rotatedDate | Instant | колонка `rotated_date`, опционален: null — активный токен, значение — уже ротирован (признак для reuse-detection, см. §5) |

Индекс `idx_refresh_tokens_user_id (user_id)` (миграция `V5__refresh_tokens_user_id_index.sql`):
Postgres не создаёт индексы на FK-колонки автоматически — без него отзыв семейства токенов
(`deleteByUser`) и logout уходили в seq scan.

### Client (`clients`)
Первая предметная сущность — карточка клиента, идентифицируемого кодом KCR. Код KCR — естественный
уникальный ключ; PK — суррогатный `id` по конвенции остальных таблиц. Обязательные поля — код KCR,
ИНН, название организации; остальные заполняются по мере наличия в выгрузке (null = данных нет,
для булевых полей null ≠ false).

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, SEQUENCE `clients_seq` (шаг 50; единственный генератор id — V12, V13) |
| kcrCode | String | not null, unique — основной идентификатор клиента; канонический вид `^[A-Z]{3}\d{5}$` — при записи нормализуется к верхнему регистру (`@KcrCode` + `common/KcrCodeNormalizer`, парсер импорта — то же правило), уникальность обычным unique (citext не нужен, пп. 29–30 §10) |
| inn | String | not null, varchar(12) — 10 или 12 цифр (`@Inn`: единое с парсером импорта правило, юрлицо с 10-значным ИНН создаётся и вручную, п. 29 §10) |
| kpp | String | varchar(9), опционален — 9 цифр (`@Kpp`) |
| organizationName | String | not null |
| internalId | String | опционален — внутренний ID / лицевой счёт из выгрузки |
| workStartDate | LocalDate | колонка `work_start_date`, DATE, опционален — «Дата начала работы» (`V17`); заполняется Excel-импортом (колонка «Дата начала работы» парсилась и раньше, до клиента не доходила); правит только админ — оператору только просмотр, попытка изменить даёт 403; стереть через API нельзя (отсутствие поля в запросе = «не менять», п. 68 §10); база правила «новичок» и категории `NEWCOMER_RISK` |
| kcrActive | Boolean | опционален — действует ли KCR; null = нет данных в выгрузке |
| kcrBlocked | Boolean | опционален — заблокирован ли KCR; null = нет данных в выгрузке |
| tariff | String | опционален |
| ekbTravelTime | String | опционален — время от Екатеринбурга, формат из выгрузки |
| manager | String | опционален |
| flags | List\<String\> | колонка `flags varchar(255)[]` — специальные признаки (VIP, интегратор и др.), множество значений |
| contactPerson | String | опционален — контактное лицо клиента |
| contactPhone | String | опционален |
| contactEmail | String | опционален |
| stage | WorkStage | not null, default `NOT_IN_WORK` (`V8__client_work_fields.sql`) — этап работы, хранится отдельно от состояния передачи документов (прямое требование ТЗ); правила смены — `clients/StagePolicy` |
| assignee | User | @ManyToOne LAZY, опционален — ответственный оператор; null = не взят в работу; индекс `idx_clients_assignee_id` |
| nextContactAt | LocalDate | опционален — дата следующего контакта, обновляется событием звонка; частичный индекс `idx_clients_next_contact_at` под список «сегодня нужно» |
| createdAt | Instant | not null — появление в сервисе (`@CreatedDate`, п. 24 §10); с 2026-12-08 — фолбэк базы правила «новичок < 6 месяцев» и `NEWCOMER_RISK` при незаполненном `work_start_date`; фактически — момент загрузки строки в эту БД, а не дата подключения клиента (п. 40 §10) |

### ClientType (enum)
`VIP`, `TECH_PARTNER`, `WORKS_VIA_MP`, `NEWCOMER`. До 2026-12-08 хранился одиночной колонкой
`clients.client_type` (varchar + CHECK, `@Enumerated(EnumType.STRING)` — см. Role); с 2026-12-08
(`V17`) хранится таблицей `client_client_types` (клиент × тип, тип — varchar + CHECK по списку
значений): у клиента любое сочетание типов, значения старой колонки перенесены, колонка удалена.
`NEWCOMER` («Новичок») — ручной тип и одновременно авто-признак: клиент с датой начала работы
(`work_start_date`) менее 6 месяцев назад считается новичком и без ручного `NEWCOMER` (ровно
6 месяцев — уже не новичок); авто-новичок в `client_client_types` не хранится — вычисляется на
чтении и в наборе типов клиента отображается один раз (п. 68 §10). Ручные типы задаются
Excel-импортом — колонка «Тип клиента» принимает несколько значений через запятую/точку с
запятой, неизвестное значение даёт issue на строке — и ручным созданием/правкой карточки.
Эффективный набор клиента (ручные типы ∪ авто-новичок) — то, по чему отдаётся
`ClientResponse.clientTypes` (рядом `workStartDate` и вычисляемый `isNewcomer`) и работает
фильтр реестра по типам.

### WorkStage (enum)
`NOT_IN_WORK → IN_POOL → FIRST_CALL → WAITING_CLIENT_DEADLINE → RECHECK → SECOND_CALL →
CLAIM_WORK → COMPLETED` (`V8`, varchar + CHECK). `IN_POOL` — администратор отобрал клиента
в общий пул, оператор ещё не взял. Порядок переходов не контролируется (последовательность
может отличаться по клиентам, §11.2); права на смену — по ролям: админ — любой этап, оператор —
только рабочие (`isWorkStage()`: всё кроме `NOT_IN_WORK`/`IN_POOL`) и только своих клиентов
(решение по вопросу 1 §11.7, 2026-11-08). Повторная установка того же этапа — no-op без события.
Взятие клиента (`take`) разрешено на любом этапе — любой клиент без ответственного
(условный UPDATE `WHERE assignee_id IS NULL`, этап в условии не участвует, п. 44 §10, §11.4);
если текущий этап был `NOT_IN_WORK`/`IN_POOL`, он становится `FIRST_CALL`, рабочий этап
сохраняется. Всегда пишется событие «Взят в работу: …»; «Этап: … → FIRST_CALL» — только при
фактической смене этапа.

### DocumentTransferSnapshot (`document_transfer_snapshots`)
Срез состояния передачи документов клиента: сколько документов клиент должен был передать за отчётный
период и сколько ещё не передано, по состоянию на дату среза. Доменные правила:

- срезы только добавляются, никогда не перезаписываются: по одному отчётному периоду возможно
  несколько срезов (отслеживание динамики, например помесячно); уникальности
  (клиент, период, дата) нет — каждая загрузка создаёт новую строку;
- `totalDocuments` опционален: в реальной выгрузке срезов итог лежит в колонке «документов всего»
  (A — код KCR, D — «документов всего», E — «Всего не отправлено документов») и читается парсером;
  если в файле колонки нет, повторный срез загружается без поля и значение копируется из последнего
  среза того же клиента и периода (`SnapshotImportService.resolveTotalFromHistory`);
- % непереданных документов — производное от `notTransferredDocuments / totalDocuments`,
  в БД не хранится, вычисляется при выдаче (`DynamicsService.calculatePercent`); при неизвестном
  `totalDocuments` процент не определён (null);
- `dynamicsCategory` и `previousNotTransferred` заполняются при импорте среза: история клиента
  (сохранённые и новые срезы) сортируется по дате, оба значения пересчитываются для всех срезов
  каждого затронутого импортом клиента (обновляются только изменившиеся строки, одна батчевая
  запись; срезы клиентов, которых импорт не трогал, не пересчитываются — единовременного
  пересчёта нет). Списки и сводки (`ClientDebtInfo`) категорию пересчитывают по текущей истории,
  а не читают из колонки; исключение с 2026-12-14 — долговые фильтры списка на обзвон
  (`clients/DebtFilters`, п. 49 §10): фильтрация по категории идёт в БД по сохранённой
  `dynamics_category` (доверие сохранённому; срез с NULL-категорией категорийным фильтром не
  проходит).

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, SEQUENCE `document_transfer_snapshots_seq` (шаг 50; единственный генератор id — V12, V13) |
| client | Client | @ManyToOne LAZY, not null — FK `client_id` на `clients` |
| reportingPeriod | String | not null — свободный формат («2025 год», «1 квартал 2026») |
| snapshotDate | LocalDate | not null — дата, на которую актуальны данные |
| totalDocuments | Integer | опционален; CHECK (>= 0) |
| notTransferredDocuments | Integer | not null; CHECK (>= 0 и <= totalDocuments, когда total задан) |
| dynamicsCategory | DynamicsCategory | enum, опционален; колонка `dynamics_category varchar(32)` + CHECK по списку значений (`V11__snapshot_dynamics_and_call_list.sql`) |
| previousNotTransferred | Integer | опционален; колонка `previous_not_transferred int` — значение долга из предшествующего среза |

Индекс `idx_document_transfer_snapshots_client_period_date (client_id, reporting_period,
snapshot_date)` покрывает выборку динамики по клиенту/периоду и поиск последнего среза для
наследования total (индекс на FK создаётся явно — Postgres не строит их автоматически; то же
для `refresh_tokens.user_id`, см. выше).

### DynamicsCategory (enum)
`NO_DEBT`, `FIRST_OCCURRENCE`, `DECREASING`, `UNCHANGED_OR_GROWING`, `REAPPEARED`,
`PERSISTENT`, `NEWCOMER_RISK` (`V11`, varchar + CHECK). Детерминированный расчёт выполняет
`snapshots/DynamicsService` — дважды: при импорте среза (категория сохраняется в строку среза) и
на лету при построении списков (`WorklistService`, `ClientDebtInfo`).

Как реализовано (правило 2026-12-03, сравнение в пределах отчётного периода — как записано
в §11.2; с 2026-12-08 «новичок» — менее 6 месяцев между датой среза и `clients.work_start_date`,
при её отсутствии — `clients.created_at`; ровно 6 месяцев — уже не новичок). Для среза
с долгом > 0, не относящегося к новичку: `prevSame` — последний по дате (затем по id) более
ранний срез того же периода (период сравнивается без учёта регистра); `finalStates` — последний
срез каждого другого периода с датой не позже текущего; `carriedDebt` — хотя бы один final state
с долгом; `earlierDebt` — хотя бы один более ранний срез любого периода с долгом. Если `prevSame`
есть: долг `prevSame` = 0 → `REAPPEARED`; долг меньше → `DECREASING`; иначе `carriedDebt` →
`PERSISTENT`, иначе `UNCHANGED_OR_GROWING`. Если `prevSame` нет: нет `earlierDebt` →
`FIRST_OCCURRENCE`; `carriedDebt` → `PERSISTENT`; иначе `REAPPEARED`. `NO_DEBT` и
`NEWCOMER_RISK` проверяются первыми; `NEWCOMER_RISK` не назначается срезу с датой раньше базы
правила (`work_start_date`, при её отсутствии `created_at`). `previous_not_transferred` —
значение `prevSame` (null, если его нет).

### CallListItem (`call_list_items`)
Единый закреплённый список на обзвон (пул обзвона, §11.4; `V11__snapshot_dynamics_and_call_list.sql`):
администратор выставляет фильтры по долгу, проценту непереданных и низкой динамике, предпросматривает
список и закрепляет его для всех операторов. Список один для всех; изменять и пересоставлять его
может только администратор.

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, IDENTITY |
| client | Client | @ManyToOne LAZY, not null, unique (`uk_call_list_items_client`, ON DELETE CASCADE) |
| createdBy | User | @ManyToOne LAZY, not null — администратор, закрепивший список |
| createdAt | Instant | not null — момент фиксации списка |
| position | Integer | not null, default 0 — порядок отображения в пуле (индекс `idx_call_list_items_position`) |

### ClientEvent (`client_events`)
Единая история клиента (сценарии 6, 9, 10, 12 ТЗ; `V9__client_event.sql`): любая мутация
(звонок, письмо, комментарий, смена этапа, переназначение, загрузка данных, претензия,
санкция) оставляет запись с датой, временем и автором. Одна широкая таблица с типом и
nullable-полями; выдаётся хронологически от новых к старым (индекс
`idx_client_events_client_created (client_id, created_at DESC, id DESC)`).

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, SEQUENCE `client_events_seq` (шаг 50; единственный генератор id — V12, V13) |
| client | Client | @ManyToOne LAZY, not null |
| author | User | @ManyToOne LAZY, not null — автор действия |
| createdAt | Instant | not null (`@CreatedDate`), колонка `created_at` |
| type | ClientEventType | not null, varchar + CHECK |
| comment | String | text — общий для всех типов; автокомментарии системных событий на русском («Этап: X → Y», «Ответственный: A → B») |
| callResult | CallResult | только для CALL (CHECK) |
| agreement | String | text — договорённость, только для CALL |
| clientDeadline | LocalDate | срок со стороны клиента, только для CALL |
| nextContactAt | LocalDate | дата следующего контакта; CALL с этим полем обновляет `clients.next_contact_at` |
| recordUrl | String | text — ссылка на запись разговора (CALL); в DTO проверяется `@Pattern` `(?i)^https?://\S+$` — иначе 400 `VALIDATION_FAILED`, пустая строка нормализуется в null |

### ClientEventType (enum)
`CALL`, `LETTER_SENT`, `COMMENT` — заводятся вручную через `POST /clients/{id}/events`
(сервис отклоняет системные типы — `EVENT_TYPE_NOT_ALLOWED`); `STAGE_CHANGED`,
`ASSIGNEE_CHANGED`, `IMPORT`, `CLAIM`, `SANCTION` — только сервисным слоем
(`ClientEventService.record`) при соответствующих мутациях. Поля результата/договорённости/
сроков/ссылки разрешены только CALL (`EVENT_FIELD_NOT_ALLOWED`), результат звонка обязателен
(`CALL_RESULT_REQUIRED`); CALL с `stage` меняет этап по правилам StagePolicy и создаёт
отдельное событие STAGE_CHANGED в той же транзакции.

### CallResult (enum)
`CONNECTED`, `NO_ANSWER`, `CALLBACK_LATER`, `WRONG_NUMBER` (принято 2026-11-08, вопрос 3 §11.7;
содержательные детали — договорённость и сроки — несут поля события, а не значения перечисления).

### Claim (`claims`) и Sanction (`sanctions`)
Претензионная работа (`V10__claim_sanction.sql`, §11.4): претензии и санкции добавляет и
меняет администратор, каждая мутация дублируется событием CLAIM/SANCTION в истории клиента
(автокомментарии: «Претензия №ПР-1 зарегистрирована (статус NEW)», «…: статус NEW → SENT»,
«Санкция «приостановка» по претензии №ПР-1: статус PLANNED → APPLIED»).

Claim: id PK; client @ManyToOne not null (индекс `idx_claims_client_id`); `number`
varchar(64) not null — внешний номер, иммутабелен; `claimDate` DATE not null;
`incidentNumber` varchar(64) опционален; `receivedByClientAt` DATE опционален — дата
получения клиентом; `status` ClaimStatus not null default `NEW`; `comment` text;
`createdAt` Instant not null.

Sanction: id PK; claim @ManyToOne not null (индекс `idx_sanctions_claim_id`); `name`
varchar(128) not null — свободный текст (справочник доступных санкций не определён, §11.7);
`status` SanctionStatus not null default `PLANNED`; `createdAt` Instant not null.

### ClaimStatus / SanctionStatus (enum'ы)
ClaimStatus: `NEW`, `SENT`, `RECEIVED`, `SATISFIED`, `CANCELLED`; SanctionStatus: `PLANNED`,
`APPLIED`, `CANCELLED` (наборы приняты 2026-11-08, вопрос 3 §11.7; расширение — миграцией
CHECK-констрейнта). Хранятся varchar + CHECK, PATCH-семантика «null = не менять». «Незакрытые»
претензии (кросс-клиентский `GET /api/v1/claims` и инструмент чата ml `find_open_claims`,
2026-12-06) — статусы `NEW`/`SENT`/`RECEIVED`.

### ImportSession (`import_session`)
Загрузка Excel как единица работы (`V14__import_sessions.sql`, 2026-12-03): импорт переведён на
staging — предпросмотр разбирает файл один раз и в одной транзакции сохраняет сессию (статус
`PREVIEWED`) со строками (`import_row`), файлом (`import_session_file` — bytea, связь 1:1,
unique `session_id`, ON DELETE CASCADE) и счётчиками; применение, пересчёт и отзыв идут по id
сессии (`imports/ImportSessionService`), повторной загрузки файла не требуется. Доменные правила:

- жизненный цикл `PREVIEWED` → `APPLIED` (подтверждение) | `REJECTED` (отзыв); подтверждать может
  любой администратор, не только загрузивший, — автор событий `IMPORT` и есть подтверждающий
  (в комментарии события — номер загрузки);
- применение — одна транзакция: строка сессии читается с блокировкой (`PESSIMISTIC_WRITE`),
  статус проверяется (`APPLIED` → 409 `IMPORT_SESSION_ALREADY_APPLIED`, `REJECTED` → 409
  `IMPORT_SESSION_REJECTED`), план строится заново по текущей базе; расхождение с сохранённой
  классификацией строк — 409 `IMPORT_SESSION_STALE`, ничего не записывается: пользователь
  пересчитывает превью (`POST …/refresh`) и подтверждает заново;
- пересчёт и отзыв доступны только для `PREVIEWED`; отзыв сразу удаляет строки и файл — у
  отклонённой сессии остаются заголовок и счётчики;
- признак устаревания (`stale` в карточке) считается только в карточке, при пересчёте и применении,
  в списке его нет;
- `duplicateSession` — зарезервирован: на стадии 2 туда запишется id последней применённой сессии
  с тем же типом, хешем файла и параметрами среза (предупреждение о повторной загрузке того же
  файла; сама загрузка не блокируется).

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, IDENTITY |
| importType | ImportType | not null — `CLIENTS`/`SNAPSHOTS`, varchar + CHECK |
| status | ImportSessionStatus | not null — `PREVIEWED`/`APPLIED`/`REJECTED`, varchar + CHECK |
| fileName | String | not null — имя из загрузки без фрагментов пути, обрезано до 255 символов, пустое → `import.xlsx` |
| fileSize | long | not null — размер файла в байтах |
| fileSha256 | String | not null, `varchar(64)` — SHA-256 содержимого файла, шестнадцатеричная строка |
| snapshotDate | LocalDate | опционален — дата среза (только `SNAPSHOTS`); при применении больше не передаётся — берётся из сессии |
| reportingPeriod | String | опционален — отчётный период как введён администратор (только `SNAPSHOTS`) |
| skippedSheets | List\<String\> | колонка `skipped_sheets varchar(255)[]`, как `flags` у `Client` |
| rowsTotal, createCount, updateCount, unchangedCount, unmatchedCount, issueCount | int | not null — счётчики строк по действиям; `unchangedCount` до стадии 3 всегда 0; `issueCount` считает `ISSUE` и `SKIPPED` вместе |
| duplicateSession | ImportSession | @ManyToOne LAZY, опционален — `duplicate_session_id`, зарезервирован (стадия 2) |
| createdBy | User | @ManyToOne LAZY, not null — кто загрузил |
| createdAt, previewedAt | Instant | not null — момент создания и предпросмотра (`previewedAt` обновляется при пересчёте) |
| appliedBy, appliedAt | User, Instant | опциональны — проставляются при применении |
| rejectedBy, rejectedAt | User, Instant | опциональны — проставляются при отзыве |

Индексы (`V14`): `idx_import_session_status_created_at (status, created_at DESC)` и
`idx_import_session_created_by_status (created_by_id, status)` — список загрузок с фильтрами по
статусу и «Мои загрузки»; `idx_import_session_type_sha256 (import_type, file_sha256)` — поиск
последней применённой сессии с тем же файлом (стадия 2).

### ImportRow (`import_row`)
Staging-строка сессии (`V14__import_sessions.sql`): одна строка на команду (`ClientUpsertCommand`
или `SnapshotCreateCommand`, сериализованную в `payload`) или на ошибку разбора; после применения
остаётся в таблице как журнал загрузки — версии записей клиентов и срезов не заводятся. Загрузка
команд, перезапись классификации при пересчёте и сравнение с планом — `imports/ImportRowService`.

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, SEQUENCE `import_row_seq` (шаг 50, `allocationSize = 50` — строки вставляются батчем; `V14`) |
| session | ImportSession | @ManyToOne LAZY, not null — FK `session_id`, ON DELETE CASCADE |
| rowNo | int | not null, колонка `row_no` — сквозной номер: команды в порядке разбора, затем ошибки разбора |
| action | ImportRowAction | not null — `CREATE`/`UPDATE`/`UNCHANGED`/`UNMATCHED`/`ISSUE`/`SKIPPED`, varchar + CHECK |
| kcrCode | String | опционален — код KCR строки, заполняется там, где он есть |
| targetClientId | Long | опционален — id затронутого клиента; обычная колонка, ассоциации с `Client` нет |
| sheet, excelRow, excelColumn | String, Integer, String | опциональны — адрес строки в файле (для ошибок разбора) |
| message | String | varchar(1024), опционален — причина отбрасывания (`ISSUE`/`SKIPPED`) |
| resolvedTotal | Integer | опционален — только у срезов: итог, который будет записан (из файла или унаследованный) |
| payload | String | колонка `payload jsonb` — команда как JSON; у `ISSUE` (с 2026-12-04) — обёртка `{"command": <частичная команда>, "problemFields": {…}}`: частичная команда — все значения строки файла, кроме отбракованных полей (они null; у дублей кода KCR команда полная) — плюс карта сырых значений отбракованных полей этой строки файла; у записей промежуточной сборки в `payload` лежит «голая» команда без обёртки; пусто только у ошибок уровня листа |

Классификация: `CREATE` — будет создан клиент или срез; `UPDATE` — поля клиента будут обновлены;
`UNCHANGED` — «поля не изменятся», зарезервирован до стадии 3 (настоящий расчёт различия полей
не сделан, любая команда обновления пока классифицируется как `UPDATE` и пишет событие `IMPORT` —
п. 50 §10); `UNMATCHED` — кода KCR нет среди клиентов (срезы); `SKIPPED` — команду применить нельзя
(новый клиент без ИНН или названия), причина в `message`; `ISSUE` — строка отброшена при разборе
файла, `payload` — обёртка `{command, problemFields}`: частичная команда строки и сырые значения
отбракованных полей (см. таблицу выше), адрес — в
`sheet`/`excel_row`/`excel_column`. Индексы (`V14`):
`idx_import_row_session_action (session_id, action)` и `idx_import_row_session_row_no
(session_id, row_no)` — постраничная выдача строк карточки с фильтром по действию. Ориентир
объёма: загрузка клиентов — около 6 тыс. строк на файл, `payload` — около 0,5 КБ.

**Правка строки (2026-12-04).** Проблемную строку сессии (`ISSUE`, `SKIPPED`, `UNMATCHED`) можно
исправить, пока сессия в статусе `PREVIEWED`: `PUT /api/v1/import/sessions/{id}/rows/{rowId}/client`
(сессии `CLIENTS`, тело `ImportClientRowRequest`) и `PUT …/rows/{rowId}/snapshot` (сессии
`SNAPSHOTS`, тело `ImportSnapshotRowRequest`), обе операции — только `ADMIN`. Строки, отброшенные
парсером (`ISSUE`), с 2026-12-04 хранят обёртку `{"command": <частичная команда>,
"problemFields": {…}}`: частичную команду (все значения строки файла, кроме отбракованных полей —
они null; у дублей кода KCR команда полная) и карту сырых значений отбракованных полей, поэтому
форма правки предзаполнена, а отбракованные поля подставлены значениями из файла (у селектов и
поля даты сырое значение видно только в подсказке). Запрос заменяет
команду строки (`payload`); строка повторно классифицируется по текущей базе тем же `plan`, что
и предпросмотр (для одной команды), — обновляются `action`, `kcr_code`, `target_client_id`,
`resolved_total`, `message`, адрес ошибки разбора (`sheet`, `excel_row`, `excel_column`)
сбрасывается, счётчики сессии пересчитываются; `previewed_at` не меняется — правка не является
пересчётом. Ответ — обновлённый `ImportRowResponse`; теперь он несёт и `id`, `clientCommand`,
`snapshotCommand` (сохранённая команда; у строк без `payload` — null) и `problemFields` — карту
сырых значений отбракованных полей строки файла (у обычных строк и строк старого формата — null).
Валидация — те же правила
формата, что при разборе файла: код KCR (`KcrCodeValidator.REGEX`), ИНН (10 или 12 цифр, если
заполнен), КПП (9 цифр, если заполнен); у срезов счётчики — целые неотрицательные,
`notTransferredDocuments` обязателен и не превышает `totalDocuments` (400
`IMPORT_ROW_COUNTS_INVALID`), нарушение формата полей — 400 `VALIDATION_FAILED`; дату среза и
отчётный период срез берёт из сессии, не из запроса. Пустые строки сохраняются как null, код KCR
обрезается и приводится к верхнему регистру. Код KCR не должен совпадать с кодом другой строки
той же сессии (409 `IMPORT_ROW_KCR_CODE_DUPLICATE`) — иначе применение сессии упрётся в дубль;
строки `ISSUE` из проверки исключены (`existsBySessionIdAndKcrCodeAndActionNotAndIdNot` с
действием `ISSUE`) — они никогда не применяются и не должны мешать исправлению одной строки
из группы дублей;
строки нет в сессии — 404 `IMPORT_ROW_NOT_FOUND`; действие не в редактируемом наборе или тип
эндпоинта не совпал с типом сессии — 409 `IMPORT_ROW_NOT_EDITABLE`; применённая/отозванная сессия
— 409 `IMPORT_SESSION_ALREADY_APPLIED`/`IMPORT_SESSION_REJECTED`. Код:
`ImportSessionService.updateClientRow`/`updateSnapshotRow` (блокировка строки и проверка статуса
как у apply/refresh, через `lockedSession`), `ImportRowService.rewriteRow` (две перегрузки),
`ImportRowRepository.findBySessionIdAndId` и
`existsBySessionIdAndKcrCodeAndActionNotAndIdNot`; фронтенд —
кнопка «Изменить» и инлайн-форма `ImportRowEditForm` на проблемных строках панели предпросмотра
(`ImportSessionView`). Ограничения — п. 66 §10: правка не логируется — кто, когда и что изменил,
не сохраняется, прежний `payload` затирается и исходные значения остаются только в скачиваемом
файле загрузки.

Отбракованные поля заполняются значением из файла (2026-12-04). Парсеры при отклонении поля
складывают его сырое значение в карту `problemFields` записи `ParseIssue` (имя поля команды →
текст ячейки; для пустой ячейки — пустая строка); карта одна на строку файла и содержит все её
отбракованные поля: у клиентов это `kcrCode`, `inn`, `kpp`, `clientType`, `kcrActive`,
`kcrBlocked`, `workStartDate`, у срезов — счётчики (при «не передано больше, чем всего»
помечаются оба), у дублей кода в файле — `kcrCode`. В staging карта попадает в `payload`
`ISSUE`-строки: там лежит обёртка `{"command": <частичная команда>, "problemFields": {…}}`;
записи промежуточной сборки, где в `payload` лежала «голая» команда, читаются как раньше (карты
в них нет). Наружу карта уходит полем `problemFields` ответа строк. Форма правки подставляет
значение из файла в пустое текстовое поле (у селектов и поля даты сырое значение видно только
в подсказке), выделяет проблемные поля классом `field-problem` и подписывает их: «Значение из
файла: «…»» либо «В файле поле пустое». Подставленное значение проходит обычную проверку формы,
поэтому сохранить его «как есть» нельзя. Подсветка и подсказка действуют, только пока текущее
значение поля не проходит проверку формы; исправленное поле перестаёт быть красным.

Снятие соседних проблем той же строки (2026-12-04). Строка файла с несколькими браками даёт по
одной `ISSUE`-строке на каждую проблему. Форма правки показывает и исправляет всю строку файла,
поэтому сохранение правки `ISSUE`-строки дополнительно удаляет остальные `ISSUE`-строки того же
листа и того же номера строки
(`ImportRowRepository.findBySessionIdAndSheetAndExcelRowAndActionAndIdNot`, затем `deleteAll`);
счётчики сессии пересчитываются по оставшимся строкам. До этого вторая проблема той же строки
после правки первой неизбежно получала `IMPORT_ROW_KCR_CODE_DUPLICATE`.

### EmailTemplate (`email_templates`)
Справочник шаблонов писем клиентам (`V15__email_letters.sql`, 2026-12-06, домен `emails/`): `code`
varchar(64) not null, уникален (`uq_email_templates_code`); `name` varchar(255) not null — русское
название для списка в UI; `subject` и `body` — TEXT not null, сырые шаблоны с плейсхолдерами вида
`{{ключ}}`. PK — IDENTITY. Сид миграции — три шаблона: `CALL_MISSED` («Если не дозвонились»),
`CALL_SUMMARY` («Письмо после успешного звонка»), `MEETING_AGENDA` («Письмо, если клиент запросил
адженду»); тексты сидов — дословные формулировки продукта, не редактируются. Метаданные ручных
полей (extras, 2026-12-07): CALL_MISSED и MEETING_AGENDA — без ручных полей, CALL_SUMMARY —
`deadline` («Срок передачи документов», вводит оператор); автоматический `deadline` CALL_MISSED
(+14 дней) в метаданные не входит и остался без изменений.

### EmailDraft (`email_drafts`)
Черновик письма клиенту (`V15__email_letters.sql`, 2026-12-06): составляется из шаблона
ИИ-заполнением и проходит ревью в карточке клиента, отправка — реальный SMTP с бэкенда. Жизненный
цикл `PENDING` → `SENT`; отправка не-`PENDING` черновика — 409 `EMAIL_DRAFT_ALREADY_SENT`,
черновик не найден или принадлежит другому клиенту — 404 `EMAIL_DRAFT_NOT_FOUND`.

| Поле | Тип | Ограничения |
|---|---|---|
| id | Long | PK, IDENTITY |
| client | Client | @ManyToOne LAZY, not null — FK `fk_email_drafts_client`, индекс `idx_email_drafts_client` |
| templateCode | String | varchar(64) not null — код шаблона (FK нет); `templateName` в ответах резолвится по коду, у удалённого шаблона — сам код |
| recipientEmail | String | varchar(255) not null — получатель; при составлении проверяется на «похоже на email» (400 `EMAIL_RECIPIENT_INVALID`) |
| subject, body | String | TEXT not null — заполненные тема и текст |
| status | EmailDraftStatus | not null — `PENDING`/`SENT`, varchar + CHECK `ck_email_drafts_status` |
| createdBy | User | @ManyToOne LAZY, not null — кто составил (FK `fk_email_drafts_user`) |
| createdAt | Instant | not null |
| sentAt | Instant | опционален — проставляется при отправке |

**Составление (2026-12-06; редакция 2026-12-07).** `POST /api/v1/clients/{id}/emails/drafts` — одна транзакция без
фоновых задач: доступ (`EmailAccessPolicy`), клиент существует (`CLIENT_NOT_FOUND`), шаблон по
`code` (`EMAIL_TEMPLATE_NOT_FOUND`), получатель непуст и похож на email (`EMAIL_RECIPIENT_INVALID`),
единственное ручное extras — `deadline` CALL_SUMMARY — непусто (`EMAIL_EXTRA_REQUIRED`, сообщение
называет поле лейблом). Факты (словарь для kcr-ml): автоматические — `organizationName`,
`kcrCode`, `operatorName` (displayName пользователя, пустой → username), `contactFullName` —
«Имя Отчество» менеджера клиента, разбирается из свободного текстового поля `clients.manager`
(«Фамилия Имя Отчество»): 3 слова и больше → 2-е и 3-е; 2 слова → оба, если второе похоже на
отчество, иначе только второе; 1 слово → как есть; пустой `manager` → тот же разбор
`contactPerson`; оба пусты → «коллега». `period` — `reporting_period` последнего среза клиента
(`document_transfer_snapshots`, последний по `snapshot_date`, затем по `id`) — для всех шаблонов;
оператор период больше не вводит, срезов нет → `EMAIL_EXTRA_REQUIRED` «Отчётный период не найден:
у клиента нет ни одного среза». Ручное поле одно — `deadline` CALL_SUMMARY (вводит оператор);
у CALL_MISSED `deadline` бэкенд считает сам — дата составления (Europe/Moscow) + 14 дней,
формат «20 декабря 2026 г.»
(`DateTimeFormatter.ofPattern("d MMMM yyyy 'г.'", new Locale("ru"))`). `doxiUrl`/
`instructionUrl`/`courierAddress`/`postAddress` бэкенд в facts не кладёт — kcr-ml подставляет
их из своего окружения (§7, §11.4). Заполнение вызывает
kcr-ml `POST /api/v1/ai/letters/fill` (§11.4); недоступен ml — 503 `AI_SERVICE_UNAVAILABLE`.
Целостность — `emails/LetterIntegrityValidator.isIntact(templateText, filledText)` и для subject,
и для body: заполненный текст не содержит `{{`, а все литеральные сегменты шаблона (разрез по
`\{\{[A-Za-z0-9]+\}\}`) встречаются в нём в исходном порядке (последовательный indexOf; сравнение
после нормализации пробелов `seg.replaceAll("\\s+", " ").trim()` — LLM склонен схлопывать двойные
пробелы, слова и пунктуация строго) — провал → 502 `LETTER_FILL_INVALID`, черновик не сохраняется.
Ответ — `EmailDraftResponse{id, clientId, templateCode, templateName, recipientEmail, subject,
body, status, createdAt, sentAt}`; список черновиков клиента — последние 20, новые раньше.

## 5. Аутентификация (JWT)

Схема stateless, без сессий (`SessionCreationPolicy.STATELESS`), CSRF отключён.

- Пароли хранятся как BCrypt-хеш в формате `DelegatingPasswordEncoder` — с префиксом
  алгоритма (`{bcrypt}$2a$…`): хеш самоописываем, алгоритм — свойство строки в БД, а не
  выбор класса; смена дефолта (например, на `{argon2}`) — смена кодировщика, без миграции
  уже записанных хешей. Хеши, записанные до внедрения префиксов (голый `$2a$…`), матчатся
  fallback-BCrypt (`setDefaultPasswordEncoderForMatches`) — миграция данных не нужна.
- Access-токен: подпись HS256 (HMAC-SHA256, ключ из `jwt.secret`; алгоритм закреплён явно
  и в выдаче, и в декодере — совпадение обязательно), subject = `user.getId()`
  (username изменяем — идентификация в токене не должна ломаться при переименовании),
  claims: `preferred_username` (бывший subject, для отображения/фронта), `display_name`
  (публичное имя, с 2026-12-06; токены, выданные раньше, — клиентский fallback на
  `preferred_username`, без bump'а token-version), `email`, `roles`,
  `jti` (UUID, уникален у каждого токена — задел под серверный блок-лист); срок —
  `jwt.access-expiration` (15 мин). Токены, выданные до смены subject (раньше username),
  после выката невалидны: нечисловой subject → `InvalidBearerTokenException` в конвертере → 401;
  клиент обновляет пару через `/refresh` (refresh-токены от схемы access-токена не зависят).
- Refresh-токен: сырой UUID отдаётся клиенту, в БД хранится только его SHA-256-хеш,
  поиск — по хешу; срок — `jwt.refresh-expiration` (7 дней).
- Проверка access-токена — resource server Spring Security (п. 23 §10, заменён рукописный
  `JwtAuthenticationFilter`): `BearerTokenAuthenticationFilter` → `NimbusJwtDecoder`
  (бин в `SecurityConfig`: валидация HMAC-подписи и срока, один парсинг на запрос) →
  `JwtAuthenticationConverter` (`security/`): subject → id, пользователь загружается
  `CustomUserDetailsService.loadUserById` через Caffeine-кэш (TTL 30 с, максимум 10 000 —
  БД выведена из горячего пути, п. 20 §10; удаление пользователя и смена роли подхватываются
  в пределах TTL), итог — `UserAuthenticationToken` с principal `CustomUserDetails`
  (контроллеры и сервисы не зависят от типа токена ресурсного сервера). jjwt остаётся только
  на выдачу (`JwtService`). Любая неудача — испорченный/истёкший токен, нечисловой subject,
  неизвестный пользователь — `AuthenticationException` → 401 (не 500).
- Имперсонация для вызовов ml (2026-12-08): `security/InternalTokenImpersonationFilter`
  (`OncePerRequestFilter`, в цепочке перед `BearerTokenAuthenticationFilter` через
  `addFilterBefore`) при наличии в запросе обоих заголовков `X-Internal-Token` и
  `X-Kcr-User-Id` сверяет токен с `app.ml.internal-token` constant-time
  (`MessageDigest.isEqual` по UTF-8-байтам), грузит пользователя
  `CustomUserDetailsService.loadUserById` из БД (роль — из БД; заголовок роли во входящих
  запросах не существует и не проверяется) и кладёт в `SecurityContext` тот же
  `UserAuthenticationToken` с principal `CustomUserDetails`, что и JWT-конвертер, —
  `@AuthenticationPrincipal`, `@PreAuthorize` и авторизация на уровне сервисов работают без
  различий. Неверный токен, нечисловой id, неизвестный пользователь — немедленный 401 через
  `RestAuthenticationEntryPoint` (единый контракт `AUTHENTICATION_REQUIRED`). Без обоих
  заголовков фильтр прозрачен (одиночный заголовок из пары не имперсонирует) — JWT-цепочка,
  включая WS-хендшейк чата по ticket'у, не изменилась. Мотивация: ml выполнял tool-вызовы к
  бэкенду под JWT пользователя, замороженным при открытии WS-соединения; JWT живёт 15 минут и
  долгие диалоги падали с 401 (выбран вариант impersonation вместо продления токена).
- `RestAuthenticationEntryPoint` отдаёт единый контракт ошибок неаутентифицированным запросам:
  **401** с телом `ErrorResponse` (JSON) вместо дефолтного 403. Подключён и в
  `exceptionHandling`, и в `oauth2ResourceServer`: ошибки самого bearer-фильтра идут через
  его failure handler, а не через exceptionHandling. Причина 401 (нет токена, плохая подпись,
  истёк, неизвестный пользователь) — в debug-лог, ответ клиенту одинаков и причину не раскрывает.
  401 сопровождается заголовком `WWW-Authenticate: Bearer`. Отказ по правам — `@PreAuthorize`
  и отказ в security-фильтр-чейне — единый контракт: 403 `ACCESS_DENIED` (§6): отказ
  `@PreAuthorize` отдаёт отдельный хендлер `GlobalExceptionHandler`, отказ внутри фильтр-чейна
  (до MVC) — `RestAccessDeniedHandler` в `exceptionHandling`.
- CORS: бин `CorsConfigurationSource` + `.cors(...)` в цепочке; источники — свойство
  `app.cors.allowed-origins` (список через запятую; в dev — `http://localhost:5173`, переопределяется
  переменной окружения `APP_CORS_ALLOWED_ORIGINS`). Разрешены методы GET/POST/PUT/PATCH/DELETE/OPTIONS
  и заголовки `Authorization`, `Content-Type`; credentials не включены (токен — в заголовке). Пустой
  список (по умолчанию) — кросс-доменные запросы не разрешены, same-origin работает без ограничений.
- Публичные маршруты: `/api/v1/auth/**` — кроме `/api/v1/auth/logout` (матчер `authenticated()`
  в `SecurityConfig` стоит раньше permitAll), и служебный `/error`; всё остальное — только
  аутентифицированным. Самостоятельной регистрации нет: `POST /api/v1/auth/register` удалён
  (2026-12-06, п. 45 §10 закрыт) — учётные записи заводит администратор
  (`POST /api/v1/users`, §11.4).
- Включена method security (`@EnableMethodSecurity`) — можно использовать `@PreAuthorize` по ролям.
- `CustomUserDetailsService` возвращает `CustomUserDetails` — record-обёртку над сущностью `User`
  (роль → authority `ROLE_<ROLE>`); она же — principal в `SecurityContext` после конвертера и в
  результате `authenticate(...)`.

Сценарии (реализованы в `AuthService`; `login`/`logout` — `@Transactional`, `refresh` — нет,
см. ниже):
- `register` — удалён (2026-12-06, п. 45 §10 закрыт): эндпоинт, сценарий и `RegisterRequest`
  сняты, интеграционный тест проверяет 404; `login`/`refresh`/`logout` не менялись. Общие с
  созданием аккаунтов правила остались: username/email — к нижнему регистру через
  `common/UserIdentityNormalizer` (п. 30 §10), email — `trim` + blank → null (п. 16 §10, то же —
  `contactEmail` в `ClientCreateRequest`/`ClientUpdateRequest`), конкурентный конфликт
  уникальности в БД ловится `GlobalExceptionHandler` как 409 с точным кодом по имени
  констрейнта/индекса (§6); использует их создание учётных записей администратором
  (`POST /api/v1/users`, §11.4).
- `login` — username нормализуется к нижнему регистру в `LoginRequest` (совпадает с записями в
  БД: вход не чувствителен к регистру, `Admin`/`admin` — один аккаунт) — далее через
  `authenticationManager.authenticate(...)` (бин в `SecurityConfig`;
  `DaoAuthenticationProvider` собирается из бинов `CustomUserDetailsService` + `PasswordEncoder`):
  любой `AuthenticationException` → единый 401 "Invalid credentials". Тайминг-атака на
  перечисление usernames закрыта самим провайдером: при `UsernameNotFoundException` он выполняет
  холостую bcrypt-сверку (`mitigateAgainstTimingAttack`), время ответа не выдаёт существование
  username. Сущность для выдачи токенов достаётся из principal (`CustomUserDetails.user()`).
  Любая неудача фиксируется счётчиком антибрутфорса (см. ниже), успех — сбрасывает его.
- `refresh` — ротация одним методом `RefreshTokenService.rotate(rawToken)` в одной транзакции:
  чтение по хешу под `@Lock(PESSIMISTIC_WRITE)` (SELECT … FOR UPDATE — конкурентные `/refresh`
  с одним токеном сериализуются: двух новых пар токенов не выдаётся, второй запрос детерминированно
  видит ротированный токен и попадает в reuse-detection, семейство отзывается вместе со свежим
  токеном победителя — клиент перелогинивается). FOR UPDATE — только на строку `refresh_tokens`:
  поиск без JOIN FETCH (пользователь инициализируется в транзакции через `Hibernate.unproxy`,
  OSIV выключен), иначе блокировка строки `users` вместе с `deleteByUser` создавала бы дедлок при
  параллельном refresh двух разных токенов одного пользователя. Неизвестный и просроченный токен →
  401 (просроченный удаляется), повторное предъявление ротированного токена (reuse-detection,
  паттерн token family) → отзыв всех токенов пользователя (`deleteByUser`) и 401; активный токен
  помечается `rotated_date` и заменяется новым. `rotate` возвращает `Optional` и не бросает
  исключение изнутри транзакции, а `AuthService.refresh` намеренно без `@Transactional` — иначе
  откат транзакции по 401 отменял бы уже сделанный отзыв семейства.
- `logout` — `POST /api/v1/auth/logout`, требует access-токен (иначе 401): пользователь берётся из
  principal (`@AuthenticationPrincipal CustomUserDetails`), отзываются **все** refresh-токены
  пользователя (`RefreshTokenService.revokeAllForUser` → `deleteByUser`) — logout закрывает все
  устройства/сессии, ответ 204. Выданный access-токен остаётся технически валиден до истечения
  срока (≤ 15 мин): схема stateless, серверного блок-листа токенов нет, хотя `jti` для него
  уже заложен (см. выше) — это осознанный компромисс (потребовалось бы общее состояние).

Антибрутфорс (п. 12 §10, закрыт 2026-10-28) — два независимых механизма:

1. **Rate limiting `POST /api/v1/auth/login`.** `AuthRateLimiter` (`security/`) вызывается
   из `AuthController` до сервиса: token bucket (Bucket4j) на пару username+IP (IP — первый адрес
   `X-Forwarded-For`, при отсутствии заголовка `remoteAddr`; username — уже нормализованный из
   `LoginRequest`; лимитирование register ушло вместе с эндпоинтом, 2026-12-06). Переполнение →
   `DomainException(TOO_MANY_AUTH_ATTEMPTS)` → **429** с телом `ErrorResponse`. Бакеты in-memory — Caffeine-кэш
   (`maximumSize` 100 000, `expireAfterAccess` 1 ч; вытеснение простаивающих ключей предохраняет
   карту от роста под скриптовым перебором username). Состояние локально для инстанса: при
   масштабировании на несколько инстансов каждый считает лимит независимо — общий store
   (например, Redis) при необходимости позже. Ограничение по паре username+IP не сдерживает
   массовый перебор с ротацией username с одного IP — при необходимости добавляется
   отдельный IP-only бакет.
2. **Блокировка аккаунта.** `users.failed_attempts` / `users.locked_until` (миграция
   `V6__user_account_lockout.sql`). Любая неудачная попытка входа (в том числе повторной попыткой
   заблокированного аккаунта — блокировка продлевается) инкрементит счётчик; при достижении
   порога (`app.security.account-lockout.max-failed-attempts`, 5) ставится
   `locked_until = now + lock-duration` (15 мин). Успешный вход сбрасывает счётчик и блокировку.
   Учёт при загрузке: `CustomUserDetails.isAccountNonLocked()` — `DaoAuthenticationProvider`
   отклоняет заблокированный аккаунт до сверки пароля (`LockedException`), ответ — тот же единый
   401 "Invalid credentials", причина не раскрывается. Инкремент выполняет
   `AccountLockoutService.registerFailedLogin` атомарным bulk-UPDATE
   (`UserRepository.registerFailedLogin`: `failedAttempts + 1` и `lockedUntil` по `case` при
   достижении порога — одним UPDATE на уровне строки, п. 31 §10; read-modify-write над сущностью
   терял инкременты при параллельных неудачных попытках) в отдельной транзакции (`REQUIRES_NEW`):
   внешний `login` помечен `@Transactional` и откатывается по 401 — без отдельной транзакции
   откат стирал бы инкремент (тот же принцип, что у refresh-ротации: мутация-последствие живёт
   вне откатывающейся транзакции, см. `refresh` выше). Сброс при успехе — симметричный условный
   bulk-UPDATE (`resetFailedLogins`: чистый аккаунт не затрагивается).

Очистка: просроченные токены (в том числе уже ротированные) удаляет `RefreshTokenCleanupJob`
(`auth/`, `@EnableScheduling` на `KcrBackendApplication`) — `@Scheduled`-cron
`app.cleanup.refresh-token-cron` (по умолчанию `0 0 4 * * *`, локальная зона сервера) вызывает
`RefreshTokenService.deleteExpired()` → `deleteByExpiryDateBefore(now)`; без job таблица
`refresh_tokens` росла бы бесконечно.

Bootstrap первого администратора (п. 27 §10, закрыт 2026-11-02) — `AdminBootstrap`
(`users/`, `ApplicationRunner`). Без него после чистого деплоя административный API мёртв:
регистрация всегда создаёт OPERATOR (с 2026-12-06 закрыта — аккаунты заводит администратор,
`POST /api/v1/users`), а создание/правка клиентов защищены `hasRole('ADMIN')`.
Каждый старт: если пользователей с ролью ADMIN нет (`existsByRole`), учётная запись создаётся
из `ADMIN_USERNAME`/`ADMIN_PASSWORD` (username — через `UserIdentityNormalizer` к нижнему
регистру, как все записи `users`; пароль — тем же `PasswordEncoder`, роль ADMIN, email NULL);
есть хоть один ADMIN — no-op (идемпотентно). Учётные данные не заданы: prod — fail-fast при
старте (чистый деплой без возможности управления не должен подниматься), dev — WARN и
продолжение (значения — из `.env`, см. §7). Занятый username (например, OPERATOR с тем же
именем — exists-проверка по нормализованному значению) — ошибка конфигурации, fail-fast в
обоих профилях. Для эксплуатации — одноразовая команда `--create-admin`: создаёт учётную
запись из тех же переменных независимо от существующих ADMIN (добавление администраторов),
после чего приложение завершается (`SpringApplication.exit`; при работающем инстансе
запускать с `--server.port=0`, см. §8).

**kcr-ml за бэкендом.** Сервис ИИ-помощника (§1) недоступен браузеру напрямую и не проверяет
токены: аутентификация, роль и права — только здесь. Домен `ai/` (§3) принимает запрос
пользователя, после проверки добавляет внутренний сервисный токен (`app.ml.internal-token`,
≥ 32 байт, иначе приложение не стартует) и заголовки утверждения личности (`X-Kcr-User-Id`,
`X-Kcr-User-Role`), токен пользователя пробрасывает как есть — kcr-ml отправляет его обратно
с GET-запросами данных, права на данные снова считает бэкенд. Из прокси остались только чат,
brief и prioritize; аналитические GET-маршруты и `export/xlsx` удалены 2026-12-08 — аналитика
стала нативными эндпоинтами бэкенда `GET /api/v1/analytics/{summary,dynamics,top-debt,operators}`
(обе роли), xlsx-экспорт — бэкендовым ADMIN-эндпоинтом `POST /api/v1/analytics/export/xlsx`
(§3, §11.4). `prioritize` — `hasRole('ADMIN')` на бэкенде: оператору отвечается 403,
до kcr-ml запрос не доходит.
WebSocket чата (`/api/v1/ai/chat`): браузер не может поставить заголовок на WebSocket, поэтому
фронт сначала получает одноразовый ticket — `POST /api/v1/ai/chat/ticket` (обычный
аутентифицированный запрос) → 256 бит `SecureRandom`, живёт 30 секунд, привязан к access-токену,
гасится атомарно при первом использовании (`ChatTicketService`, Caffeine-кэш в памяти инстанса —
то же ограничение, что у антибрутфорс-лимитера). Handshake с `?ticket=` проходит штатную
проверку resource server: `ChatTicketBearerTokenResolver` меняет ticket на привязанный токен,
повторный или чужой ticket → 401 до upgrade. Если kcr-ml недоступен или отверг внутренний токен —
503 `AI_SERVICE_UNAVAILABLE` (для чата — отказ handshake с тем же статусом), а не 401:
несовпадение секретов не должно выглядеть как истёкшая сессия.

**Сессии диалога (2026-12-08, сторона kcr-ml — бэкендовый релей не менялся и пересылает кадры
как есть).** Чат больше не привязан к WS-соединению: реестр сессий kcr-ml
(`ml/src/kcr_ml/application/session_registry.py`) ведёт сессии по ключу
(user_id, conversation_id), user_id берётся из identity-заголовков handshake; реестр создаётся
в `app.state` ml. Кадр `user_message` получил опциональное поле `conversation_id` (1–64 символа,
`[A-Za-z0-9_-]`, UUID с фронтенда); невалидный — кадр ошибки `VALIDATION_FAILED` и close 1008,
без поля — прежнее поведение (сессия в соединении). Неактивные сессии выселяются лениво по TTL
`ai_chat_session_ttl_minutes=120`, потолок `ai_chat_max_sessions=200` вытесняет наименее
активные, per-session `asyncio.Lock` сериализует ходы. История диалога хранится целыми ходами,
включая tool-сообщения — модель помнит выдачи инструментов между ходами (содержимое
tool-сообщений в истории обрезается до `ai_chat_tool_history_chars=3000` с маркером
«…[обрезано]»), лимит `ai_chat_history_limit=20` сообщений режется только целыми ходами.
Durable-хранилища нет — перезапуск ml теряет активные диалоги (компромисс, вариант с БД
отложен); история и `conversation_id` живут на фронтенде в localStorage, поэтому диалог
переживает переподключение WS и перезагрузку страницы (§9).

## 6. Исключения и контракт ошибок

Единая точка правды об ошибках API — enum `ErrorCode` (пакет `common/error/`): каждый код несёт
HTTP-статус и сообщение по умолчанию, имя константы — машиночитаемый код из ответа. Сервисы
бросают единственное доменное исключение `DomainException(ErrorCode)`; отдельный класс на каждый
статус не заводится (п. 14 §10, 2026-10-30: прежняя иерархия `BasicException`/`HttpException` +
6 предметных классов дублировала `HttpStatus` и ломала семантику is-a — наследник
`BadRequestException` отвечал 409/401/404).

`GlobalExceptionHandler` (`@RestControllerAdvice`) маппит `DomainException` и ошибки фреймворка
в единый `ErrorResponse`:

```json
{ "code": "CLIENT_NOT_FOUND", "message": "Client not found", "timestamp": "2026-10-30T12:00:00Z" }
```

- `code` — машиночитаемый код для фронтенда; `timestamp` — ISO-8601 (`Instant`), не epoch-millis;
  `message` — человекочитаемое пояснение (для ошибок валидации — сводка по полям).
- Реестр кодов (все — значения `ErrorCode`):

| Код | HTTP | Источник |
|---|---|---|
| `AUTHENTICATION_REQUIRED` | 401 | `RestAuthenticationEntryPoint` (единый контракт 401, §5) |
| `INVALID_CREDENTIALS` | 401 | login (провайдер вернул `AuthenticationException`) |
| `INVALID_REFRESH_TOKEN` | 401 | refresh (неизвестный/просроченный/ротированный токен) |
| `USERNAME_ALREADY_TAKEN` / `EMAIL_ALREADY_TAKEN` | 409 | exists-проверка и гонка в БД (констрейнт) при создании аккаунта администратором (`POST /users`; прежде — register) |
| `TOO_MANY_AUTH_ATTEMPTS` | 429 | `AuthRateLimiter` (антибрутфорс, §5) |
| `CLIENT_NOT_FOUND` | 404 | карточка/срезы/PATCH клиента |
| `CLIENT_ALREADY_EXISTS` | 409 | POST /clients: exists-проверка и гонка в БД (констрейнт) |
| `BLANK_ORGANIZATION_NAME` | 400 | PATCH /clients (пустое название) |
| `INVALID_SORT_FIELD` / `INVALID_SORT_DIRECTION` | 400 | GET /clients (whitelist сортировки) |
| `IMPORT_FILE_REQUIRED` | 400 | импорт Excel: часть `file` отсутствует в запросе (`MissingServletRequestPartException`) либо пуста (§11.4) |
| `IMPORT_FILE_UNREADABLE` | 400 | импорт Excel: файл не разбирается как книга Excel (недоверенный ввод; это клиентская ошибка, не внутренняя — причина логируется, в ответ не попадает) |
| `IMPORT_SINGLE_SHEET_REQUIRED` | 400 | импорт срезов: в файле не ровно один лист (§9) |
| `IMPORT_SESSION_NOT_FOUND` | 404 | сессия загрузки по id не существует (карточка, строки, файл, apply/refresh/discard) |
| `IMPORT_SESSION_ALREADY_APPLIED` | 409 | `POST /api/v1/import/sessions/{id}/apply`: сессия уже применена — повторное подтверждение |
| `IMPORT_SESSION_REJECTED` | 409 | `POST /api/v1/import/sessions/{id}/apply`: сессия отозвана |
| `IMPORT_SESSION_STALE` | 409 | `POST /api/v1/import/sessions/{id}/apply`: план, перестроенный по текущей базе, разошёлся с сохранённой классификацией строк (данные изменились со времени предпросмотра) — ничего не записано, сессию нужно пересчитать и подтвердить заново (§9) |
| `IMPORT_ROW_NOT_FOUND` | 404 | правка строки сессии (2026-12-04, `PUT …/sessions/{id}/rows/{rowId}/client|snapshot`): строки с таким id в этой сессии нет |
| `IMPORT_ROW_NOT_EDITABLE` | 409 | правка строки сессии: действие строки не в редактируемом наборе (`ISSUE`/`SKIPPED`/`UNMATCHED`) либо тип эндпоинта (client/snapshot) не совпал с типом сессии |
| `IMPORT_ROW_KCR_CODE_DUPLICATE` | 409 | правка строки сессии: код KCR уже используется другой строкой той же сессии — применение сессии упёрлось бы в дубликат |
| `IMPORT_ROW_COUNTS_INVALID` | 400 | правка строки среза: `notTransferredDocuments` обязателен и не должен превышать `totalDocuments` |
| `CLIENT_ALREADY_TAKEN` | 409 | `POST /clients/{id}/take`: клиент уже занят другим ответственным |
| `USER_NOT_FOUND` | 404 | `PATCH /clients/{id}/assignment`: назначаемый пользователь не существует |
| `STAGE_CHANGE_FORBIDDEN` | 403 | смена этапа оператором вне своих клиентов / вне рабочих этапов (`StagePolicy`) |
| `ACCESS_DENIED` | 403 | отказ авторизации (2026-12-03): `AccessDeniedException` от `@PreAuthorize` — отдельный хендлер `GlobalExceptionHandler` сразу отдаёт тело `ErrorResponse`; отказ внутри security filter chain (до MVC) — `RestAccessDeniedHandler` |
| `EVENT_TYPE_NOT_ALLOWED` | 400 | ручное создание системного типа события |
| `EVENT_FIELD_NOT_ALLOWED` | 400 | поля звонка (`callResult`, `agreement`, `clientDeadline`, `nextContactAt`, `recordUrl`, `stage`) у не-CALL события |
| `CALL_RESULT_REQUIRED` | 400 | событие `CALL` без результата звонка |
| `CLAIM_NOT_FOUND` / `SANCTION_NOT_FOUND` | 404 | претензия/санкция по id не существует |
| `VALIDATION_FAILED` | 400 | `MethodArgumentNotValidException` (Bean Validation DTO), `HandlerMethodValidationException` (встроенная method-validation параметров контроллера — пагинация, п. 28 §10) и `MaxUploadSizeExceededException` (файл импорта больше лимита multipart, §7) |
| `MALFORMED_REQUEST_BODY` | 400 | `HttpMessageNotReadableException` (невалидный JSON) |
| `INVALID_REQUEST_PARAMETER` | 400 | `MethodArgumentTypeMismatchException` (query/path-параметр) и `MissingServletRequestParameterException` (отсутствующий обязательный параметр; иначе попадал бы в catch-all п. 32 §10 как 500) |
| `RESOURCE_NOT_FOUND` | 404 | `NoResourceFoundException` (несуществующий маршрут) |
| `METHOD_NOT_ALLOWED` | 405 | `HttpRequestMethodNotSupportedException` (неподдерживаемый метод, 2026-12-03) |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | `HttpMediaTypeNotSupportedException` (неподдерживаемый `Content-Type`, 2026-12-03) и `MultipartException` без `IOException` в цепочке причин (не-multipart-тело в multipart-эндпоинте, 2026-12-03); `MultipartException` с `IOException` в цепочке — сбой чтения запроса, уходит как 500 `INTERNAL_ERROR` |
| `AI_SERVICE_UNAVAILABLE` | 503 | домен `ai/` (§5): kcr-ml недоступен или таймаут чтения, либо отклонил внутренний сервисный токен — конфигурационная проблема, в лог ERROR |
| `DATA_CONFLICT` | 409 | нарушение целостности БД по неизвестному констрейнту |
| `SHA256_UNAVAILABLE` | 500 | JRE без SHA-256 (недостижимо на стандартном JRE) |
| `INTERNAL_ERROR` | 500 | catch-all `@ExceptionHandler(Exception.class)` — непредвиденное исключение (п. 32 §10); причина — только в лог, ответ нейтрален. Отказ авторизации (`AccessDeniedException` от `@PreAuthorize`) в catch-all не попадает: отдельный хендлер сразу отдаёт 403 `ACCESS_DENIED`; отказ внутри security filter chain (до MVC) — тот же код от `RestAccessDeniedHandler` |

- `DataIntegrityViolationException` (гонка «exists-проверка + save» при конкурентной записи)
  различается по имени нарушенного констрейнта/индекса: Hibernate
  `ConstraintViolationException#getConstraintName`, при отсутствии обёртки в цепочке причин —
  парсинг сообщения драйвера; `uk_users_username`/`idx_users_username_lower` →
  `USERNAME_ALREADY_TAKEN`, `uk_users_email`/`idx_users_email_lower` → `EMAIL_ALREADY_TAKEN`,
  `uk_clients_kcr_code` → `CLIENT_ALREADY_EXISTS`, прочее/неизвестное → `DATA_CONFLICT`
  (всё — 409; `uk_*` — констрейнты V1/V3, `idx_*_lower` — функциональные unique-индексы
  V7, п. 30 §10; до п. 14 любое нарушение отвечало «Username or email already taken»).
- Сервисы бросают только `DomainException`; маппинг в HTTP — исключительная зона ответственности
  хендлера. Неаутентифицированным `RestAuthenticationEntryPoint` отдаёт тот же контракт
  (`AUTHENTICATION_REQUIRED`).

Пробелы контракта, найденные живым прогоном 2026-11-28 (403 с пустым телом у `@PreAuthorize`,
500 `INTERNAL_ERROR` вместо 405/415/400 у неподдерживаемого метода, `Content-Type` и multipart
без части `file`), закрыты 2026-12-03 — текущее поведение:

| Ситуация | Ответ |
|---|---|
| Недостаточно прав (`@PreAuthorize`) | 403 `ACCESS_DENIED` в теле `ErrorResponse` от отдельного хендлера `GlobalExceptionHandler`; отказ внутри security filter chain — тот же код от `RestAccessDeniedHandler` |
| Неподдерживаемый метод (напр. `DELETE /users`) | 405 `METHOD_NOT_ALLOWED` |
| Неподдерживаемый `Content-Type` (напр. `text/plain` в JSON-эндпоинт) | 415 `UNSUPPORTED_MEDIA_TYPE` |
| Не-multipart-тело (напр. JSON) в multipart-эндпоинт импорта | 415 `UNSUPPORTED_MEDIA_TYPE` (`MultipartException`); если в цепочке причин есть `IOException` (сбой чтения) — 500 `INTERNAL_ERROR`, причина в лог ERROR |
| В multipart-запросе импорта нет части `file` | 400 `IMPORT_FILE_REQUIRED` |

403, полученный через `DomainException` (`STAGE_CHANGE_FORBIDDEN`), отдаётся в едином
контракте как и прежде.

Коды домена писем (2026-12-06, `emails/`; реестр выше дополнен этим списком):

| Код | HTTP | Источник |
|---|---|---|
| `EMAIL_ACCESS_FORBIDDEN` | 403 | оператор не ответственный клиента и не админ (`emails/EmailAccessPolicy`, проверка на каждой операции с письмами) |
| `EMAIL_TEMPLATE_NOT_FOUND` | 404 | шаблона с таким `code` нет (`POST …/emails/drafts`) |
| `EMAIL_DRAFT_NOT_FOUND` | 404 | черновик не существует или принадлежит другому клиенту (`POST …/emails/drafts/{draftId}/send`) |
| `EMAIL_RECIPIENT_INVALID` | 400 | получатель пуст или не похож на email (`POST …/emails/drafts`) |
| `EMAIL_EXTRA_REQUIRED` | 400 | не хватает ввода оператора или данных клиента: пустое ручное поле `deadline` (CALL_SUMMARY) либо у клиента нет ни одного среза — отчётный период `period` взять неоткуда; сообщение называет поле лейблом или причину («Отчётный период не найден: у клиента нет ни одного среза») |
| `EMAIL_DRAFT_ALREADY_SENT` | 409 | повторная отправка черновика в статусе `SENT` |
| `MAIL_NOT_CONFIGURED` | 503 | SMTP не настроен: `app.mail.enabled=false` — бина `JavaMailSender` нет (`MailSendingService` через `ObjectProvider`) |
| `LETTER_FILL_INVALID` | 502 | заполненное ИИ письмо не прошло проверку `LetterIntegrityValidator` — черновик не сохраняется |

Недоступный или некорректно ответивший kcr-ml при составлении отвечает существующим 503
`AI_SERVICE_UNAVAILABLE`; сбой самой SMTP-отправки (после настройки) — лог ERROR и 500
`INTERNAL_ERROR`.

## 7. Конфигурация

Конфигурация — `src/main/resources/application.yaml` с профилями `dev`/`prod`
(2026-10-26, закрыт п. 5 §10 — секреты вынесены из VCS):

- `application.yaml` — общая часть: имя приложения; `spring.profiles.default=dev` (без явного
  профиля — `bootRun`, тесты — активен `dev`); JPA: `ddl-auto=validate`, OSIV выключен, батчинг
  `hibernate.jdbc.batch_size=50`, `order_inserts`, `order_updates` (INSERT/UPDATE уходят пакетами —
  вместе с sequence-генерацией id, V12/V13); лимиты multipart: `max-file-size=10MB`,
  `max-request-size=15MB`; сроки токенов (`jwt.*`); секция `app.*` (см. ниже).
- `application-dev.yaml` — локальная БД compose-стенда: `jdbc:postgresql://localhost:5433/kcr`,
  пользователь `kcr` (`DB_USERNAME` опциональна), `jwt.secret` из `JWT_SECRET`, CORS-origins
  `http://localhost:5173`; подключает `.env` (`spring.config.import`, см. ниже). С 2026-11-08 БД —
  контейнер `kcr-db-1` единого корневого `docker-compose.yml` (прежде — `kcr-backend-db-1`, ещё
  раньше — контейнер `postgres` на 5432).
- `application-prod.yaml` — подключение (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`) и
  `JWT_SECRET` строго из окружения, значений по умолчанию нет: при незаданных переменных
  приложение не стартует (fail-fast). Батчинг и лимиты multipart — общие, действуют и в prod.

Секреты в репозитории не хранятся и подставляются плейсхолдерами из переменных окружения:

| Переменная | Профили | Назначение |
|---|---|---|
| `DB_PASSWORD` | dev, prod | пароль БД |
| `JWT_SECRET` | dev, prod | HMAC-ключ для подписи JWT, ≥ 32 байт |
| `DB_URL` | prod | JDBC-URL БД |
| `DB_USERNAME` | prod; в dev опциональна (по умолчанию `kcr`) | пользователь БД |
| `ADMIN_USERNAME` | dev опциональна, prod — из окружения | username первого администратора (bootstrap при старте / `--create-admin`, см. §5); при чистом деплое в prod без учётных данных — fail-fast |
| `ADMIN_PASSWORD` | dev опциональна, prod — из окружения | пароль первого администратора (см. §5) |
| `APP_CORS_ALLOWED_ORIGINS` | опциональна | CORS-origins через запятую; в dev задана в `application-dev.yaml`, в compose подставляется из `.env` (по умолчанию `http://localhost:5173`) |
| `ML_INTERNAL_TOKEN` | dev, prod | внутренний сервисный токен домена `ai/` для kcr-ml (`app.ml.internal-token`); в kcr-ml задаётся то же значение — `AUTH_INTERNAL_TOKEN`; ≥ 32 байт, иначе fail-fast (§5) |
| `ML_BASE_URL` | prod | адрес kcr-ml для домена `ai/` (`app.ml.base-url`); в dev — `http://localhost:8000` из `application-dev.yaml` |

`JWT_SECRET` знает только бэкенд: с 2026-11-28 kcr-ml токены не проверяет (§5). Для связи с
kcr-ml нужен `ML_INTERNAL_TOKEN`, короче 32 байт бэкенд не примет (fail-fast на старте).

Прочие прикладные свойства: `app.cors.allowed-origins` (список через запятую; dev —
`http://localhost:5173`, переопределяется окружением `APP_CORS_ALLOWED_ORIGINS`, см. §5),
`app.cleanup.refresh-token-cron` (cron суточной очистки refresh-токенов, общая часть
`application.yaml`, по умолчанию `0 0 4 * * *`, см. §5), учётные данные bootstrap первого
администратора `app.admin.username`/`app.admin.password` (пустые по умолчанию, семантика
применения — в `AdminBootstrap`, см. §5), параметры антибрутфорса (§5):
`app.security.auth-rate-limit.capacity` (10) с `refill-duration` (1m) и
`app.security.account-lockout.max-failed-attempts` (5) с `lock-duration` (15m), а также связь
с kcr-ml (§5): `app.ml.base-url` (в dev — `http://localhost:8000` в `application-dev.yaml`,
в prod — строго из `ML_BASE_URL`), `app.ml.internal-token` (общая часть `application.yaml`,
в обоих профилях из `ML_INTERNAL_TOKEN`, fail-fast при отсутствии или < 32 байт),
`app.ml.connect-timeout-ms` (3000) и `app.ml.read-timeout-ms` (240000); бизнес-зона расчётов
«сегодня» `app.business-zone` (env `BUSINESS_ZONE`, по умолчанию `Europe/Moscow`, 2026-12-03):
«сегодня» считает `clients/BusinessDateService.today()` — единственное место расчёта в бэкенде;
`findDueToday` берёт «сегодня» в этой зоне через него (§9, §11.4). Gradle-задача
`test` при отсутствии переменной окружения выставляет системное свойство `ML_INTERNAL_TOKEN` с
тестовой заглушкой — `./gradlew build` не требует локального секрета.

Для локальной разработки секреты кладутся в `server/kcr-backend/.env` (копия шаблона
`.env.example`; сам `.env` в `.gitignore`). Профиль `dev` подключает его через
`spring.config.import=optional:file:.env[.properties]` — это properties-файл вида
`KEY=VALUE`, читаемый относительно рабочей директории (`bootRun` и тесты запускаются
из каталога модуля). Переменные окружения приоритетнее значений из `.env`. Для контейнерного
стенда те же значения задаёт **корневой** `.env` (шаблон — корневой `.env.example`), их
подставляет `docker-compose.yml`; в контейнере всегда `SPRING_PROFILES_ACTIVE=prod`.
Часовой пояс контейнера — UTC: cron очистки токенов `0 0 4 * * *` срабатывает в 07:00 МСК;
«сегодня» от даты UTC больше не зависит — считается в бизнес-зоне (п. 54 §10).

Схема БД управляется Flyway: SQL-миграции в `src/main/resources/db/migration` (`V1`–`V17`,
перечень ниже) применяются при старте приложения до
инициализации JPA; история — в таблице `flyway_schema_history`. В Boot 4 автоконфигурация Flyway
вынесена в отдельный модуль `spring-boot-flyway` (зависимость вместо голого `flyway-core`,
выявлено 2026-10-26: без него миграции молча не применяются и `ddl-auto=validate` падает по
«missing table»). Каталог миграций — дефолтный (`classpath:db/migration`), явно не задаётся.

| Миграция | Что делает |
|---|---|
| `V1__init.sql` | `users`, `refresh_tokens` (baseline 2026-10-25) |
| `V2__refresh_token_reuse_detection.sql` | `refresh_tokens.rotated_date` (reuse-detection, §5) |
| `V3__client.sql` | `clients` |
| `V4__document_transfer_snapshot.sql` | `document_transfer_snapshots` + индекс client/period/date |
| `V5__refresh_tokens_user_id_index.sql` | индекс `refresh_tokens.user_id` |
| `V6__user_account_lockout.sql` | `users.failed_attempts`, `users.locked_until` |
| `V7__users_case_insensitive_identity.sql` | unique-индексы `lower(username)` / `lower(email)` вместо `uk_users_*` |
| `V8__client_work_fields.sql` | `clients.stage` / `assignee_id` / `next_contact_at` / `created_at` + индексы |
| `V9__client_event.sql` | `client_events` + индекс истории |
| `V10__claim_sanction.sql` | `claims`, `sanctions` + индексы |
| `V11__snapshot_dynamics_and_call_list.sql` | `dynamics_category`, `previous_not_transferred`; `call_list_items` |
| `V12__batch_sequences.sql` | sequence-ы `clients_seq`, `client_events_seq`, `document_transfer_snapshots_seq` (шаг 50, `MINVALUE 0`) для батчинга; счётчики инициализируются текущим `MAX(id)` |
| `V13__identity_to_sequences.sql` | у `clients`, `client_events`, `document_transfer_snapshots` снят IDENTITY, колонка `id` получает `DEFAULT nextval('<таблица>_seq'::regclass)`, sequence привязана к колонке (`OWNED BY`, `MINVALUE 0`), счётчик пересинхронизирован с `MAX(id)` |
| `V14__import_sessions.sql` | сессии загрузок импорта: `import_session`, `import_session_file`, `import_row`; sequence `import_row_seq` (порция 50) |

Файлы миграций после применения не редактируются — любое изменение схемы в новую `V<n>__*.sql`.
Единственное исключение сделано 2026-11-28 для `V12` с разрешения владельца проекта: миграция ещё
не была опубликована (не запушена), но падала на пустой таблице — `setval(…, 0)` вне диапазона
sequence при `MINVALUE 1`, то есть чистая база не поднялась бы; в неё добавили `MINVALUE 0`. В базе,
где успела примениться прежняя редакция, контрольную сумму версии в `flyway_schema_history` нужно
обновить (`flyway repair`) — в dev-БД это сделано.

Дополнение 2026-12-06 — SMTP-отправка писем (домен `emails/`): зависимость
`spring-boot-starter-mail`; секция `app.mail` добавлена в общую часть `application.yaml` и
passthrough-ом в `application-prod.yaml`: `app.mail.enabled` (env `MAIL_ENABLED`, по умолчанию
`false`), `app.mail.host`/`port`/`username`/`password` (env `SMTP_HOST`, `SMTP_PORT`,
`SMTP_USERNAME`, `SMTP_PASSWORD`; порт по умолчанию 587), `app.mail.from` (env `MAIL_FROM`). Бин
`JavaMailSenderImpl` создаётся только при `app.mail.enabled=true`; отправка —
`emails/MailSendingService` (`text/plain;charset=UTF-8`, From = `app.mail.from`), переменные
добавлены в `server/kcr-backend/.env.example`. Миграция `V15__email_letters.sql` (после `V14`):
`email_templates`, `email_drafts` + сид трёх шаблонов (§4).

Дополнение 2026-12-07 — префиллы писем ушли из бэкенда: свойства `app.mail.defaults.*`, бин
`MailDefaults` и блок `defaults` ответа `GET /api/v1/email-templates` (теперь только
`templates`) удалены. Ссылки и адреса (`doxiUrl`, `instructionUrl`, `courierAddress`,
`postAddress`) при заполнении письма подставляет kcr-ml из своего окружения — `DOXI_URL`,
`DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`, `POST_ADDRESS` (настройки `doxi_url`,
`instruction_url`, `courier_address`, `post_address`, по умолчанию пустые); в
`docker-compose.yml` четыре ключа перенесены из сервиса `app` в сервис `ml`.

Дополнение 2026-12-08 — типы клиента и «Дата начала работы» (миграция `V17`): таблица
`client_client_types` — типы клиента множеством, любая комбинация
`VIP`/`TECH_PARTNER`/`WORKS_VIA_MP`/`NEWCOMER` (значения одиночной колонки `clients.client_type`
перенесены, колонка удалена), и колонка `clients.work_start_date` DATE nullable (§4).

## 8. Сборка и запуск

Предусловия: JDK 17 (toolchain — Gradle сам не скачивает, нужна установленная), Docker с
запущенным контейнером `kcr-db-1` (`docker start kcr-db-1` из корня репозитория; создаётся
`docker compose up -d db`) и файл `server/kcr-backend/.env` с `DB_PASSWORD`, `JWT_SECRET`
(шаблон — `.env.example`). Интеграционные тесты идут в эту же базу и применяют к ней миграции.

```bash
# из каталога server/kcr-backend
./gradlew build          # сборка + все тесты (нужен PostgreSQL, см. выше)
./gradlew test           # только тесты
./gradlew bootRun        # запуск приложения, http://localhost:8080 (профиль dev, БД localhost:5433)

# одноразовое создание администратора из ADMIN_USERNAME/ADMIN_PASSWORD (см. §5);
# приложение завершается после создания; при работающем инстансе добавить
# --server.port=0, чтобы не делить порт
./gradlew bootRun --args='--create-admin'
java -jar build/libs/kcr-backend-0.0.1-SNAPSHOT.jar --create-admin
```

Отчёт о тестах: `build/reports/tests/test/index.html` (число тестов по классам — §9).

Контейнерный стенд (весь монорепо, из корня репозитория; настройки — корневой `.env`):

```bash
docker compose up -d --build     # db, app (:8080), ml (порт не публикуется), frontend (:5173)
docker compose logs -f app
docker compose down              # остановить; down -v — вместе с данными БД
```

`app` собирается из `Dockerfile` (multi-stage, non-root) с профилем `prod`; в контейнере
приложение работает в UTC. Образ иммутабелен: после переключения веток или мержа с изменениями
бэкенда контейнер нужно пересобрать (`docker compose up -d --build app`).

Сборка образа (`server/kcr-backend/Dockerfile`): в build-стадии сначала копируются только скрипты
сборки (`gradlew`, `*.gradle.kts`), чтобы слой с зависимостями не инвалидировался правками
исходников; тесты при сборке образа не запускаются (`./gradlew bootJar`), кэш Gradle монтируется
через `--mount=type=cache` и переживает пересборки. В образ попадает только boot-jar
(`*SNAPSHOT.jar`; plain-вариант оканчивается на `-plain.jar`), приложение работает от
непривилегированного пользователя. Параметры JVM передаются снаружи через `JAVA_OPTS`: в стенде —
одноимённая переменная корневого `.env` (compose передаёт её в контейнер, например
`JAVA_OPTS=-Xms256m -Xmx512m`), вне compose — `-e JAVA_OPTS="…"`; пустое значение — JVM сама
выбирает размер кучи. Контекст сборки ограничен `.dockerignore`: `.env`, `.idea/`, `build/` и
`.gradle/` в него не попадают.

## 9. Текущее состояние (актуально на 2026-12-08)

### Сводка

Что реализовано (все ссылки — на разделы выше):

- аутентификация: login/refresh/logout (самостоятельная регистрация закрыта 2026-12-06 —
  учётные записи заводит администратор, `POST /api/v1/users`), ротация refresh-токенов с
  reuse-detection, антибрутфорс (rate limiting + блокировка аккаунта), bootstrap администратора (§5);
- клиенты: CRUD, поиск и фильтры, типы клиента множеством и «Дата начала работы» (2026-12-08,
  §4), атомарное взятие, переназначение, этапы (§4, §11.4);
- Excel-импорт клиентов и срезов — переведён на сессии загрузок (2026-12-03): предпросмотр разбирает
  файл один раз и сохраняет сессию со строками и файлом, подтверждение — по id сессии с проверкой
  устаревания (409 `IMPORT_SESSION_STALE`), есть история загрузок и повторное подтверждение после
  пересчёта; у срезов один лист в файле, период и дата — параметры предпросмотра, наследование
  итога, батчевая запись (§3, §11.4);
- операторский цикл: единая история клиента, ручные события, «сегодня нужно», претензии и санкции;
- динамика: 7 категорий, сохранение в срезе, сводка `ClientDebtInfo`;
- единый закреплённый список на обзвон: preview / generate / call-list / clear;
- ИИ-помощник: `/api/v1/ai/**` (домен `ai/`) — прокси и relay к kcr-ml, который наружу
  не опубликован и токенов не проверяет; аутентификация, роль и права — только бэкенд (§1, §5);
- инструменты чата kcr-ml (2026-12-06): `build_client_brief`, `find_taken_in_work`,
  `find_open_claims`, `find_untransferred_documents` — read-only поверх новых GET-эндпоинтов
  `taken-in-work`/`claims` и фильтра `hadUntransferredDocuments` списка на обзвон (§11.4);
- фронтенд `client/kcr-frontend` и сервис ИИ-помощника `ml/` — см. §1.

Состояние проверок на 2026-11-28:

| Проверка | Результат |
|---|---|
| `./gradlew build` | **183 теста, все прошли** (32 класса; `cleanTest build`, 2026-11-28). До закрытия п. 38 §10 красными были 8 интеграционных (`ClientApiIntegrationTest`, `OperatorCycleIntegrationTest`, `ClaimApiIntegrationTest`, `ImportApiIntegrationTest`) |
| `uv run pytest` (ml) | 71/71; `ruff check` и `ruff format --check` чистые |
| `npm run build` (frontend) | собирается (Vite 6, ~273 kB JS / gzip ~83 kB) |
| Живой прогон контракта ошибок | подтверждены пробелы из §6 — закрыты 2026-12-03 (§6) |

Известные проблемы и требуемые изменения — §10 (открыты пп. 18, 19, 21, 22, 24–26, 33–37,
40, 44, 46–54, 56, 58–66 и 68). Остаток плана ТЗ — §11.8.

### Хронология работ

Записи до 2026-11-08 сделаны до перехода на package-by-feature и называют **старые имена пакетов**
(слои `controller/`/`service/`/`dto/`/`model/`/`repository/`, а также `exception/`, `scheduling/`,
`bootstrap/`); текущее расположение классов — §3.

Ранний период (2026-10-11 … 2026-10-26):

- каркас приложения: SecurityConfig, JWT-инфраструктура, сущности `User`, `RefreshToken`, `Role`,
  `AuthController`, `AuthService`, `RefreshTokenService`, ранняя иерархия исключений и
  `GlobalExceptionHandler`; первые тесты `AuthServiceTest`, `RefreshTokenServiceTest`,
  `JwtServiceTest`, `AuthFlowIntegrationTest`, `KcrBackendApplicationTests` (позже многократно
  перерабатывались — см. следующие записи);
- Flyway (2026-10-25, закрыт п. 2 §10): миграции `db/migration/V1__init.sql` (базовая схема) и
  `V2__refresh_token_reuse_detection.sql` (колонка `rotated_date`, п. 3 §10), `ddl-auto=validate`.
  Dev-БД очищена от старой схемы (включая легаси-таблицы `person`, `role`, `user_roles`,
  `repository`) и создана заново применением V1+V2;
- п. 3 §10 закрыт (2026-10-26, хеширование refresh-токенов + reuse-detection): в БД хранится
  только SHA-256 от сырого UUID, клиенту отдаётся сырой токен, поиск по хешу; ротированный токен
  помечается `rotated_date`, его повторное предъявление отзывает всё семейство токенов
  пользователя; контракт `RefreshTokenService` переработан (`createRefreshToken(User)` +
  `rotate(rawToken) → Optional<RotationResult>`, см. §5); `./gradlew build` снова проходит
  (19 тестов);
- документация и `.gitignore` — в git (2026-10-26, закрыт п. 4 §10): этот файл закоммичен,
  `.gitignore` больше не игнорирует сам себя;
- п. 5 §10 закрыт (2026-10-26, секреты вне VCS + профили конфигурации): конфигурация
  переведена с `application.properties` на `application.yaml` + профили `application-dev.yaml`
  / `application-prod.yaml` (`spring.profiles.default=dev`); `DB_PASSWORD`, `JWT_SECRET`,
  `DB_URL`, `DB_USERNAME` разрешаются только из окружения (в prod — без дефолтов, fail-fast);
  для dev секреты — в `.env` вне git (шаблон `.env.example`, подключение через
  `spring.config.import=optional:file:.env[.properties]`, см. §7); избыточный
  `spring.datasource.driver-class-name` удалён (выводится из URL); `./gradlew build`
  проходит (19 тестов).
- пп. 6 и 17 §10 закрыты (2026-10-27, login через `AuthenticationManager`, PR #3 из
  `feature/auth`): `AuthService.login` переведён с ручного `findByUsername` + `matches` на
  `authenticationManager.authenticate(...)`; `DaoAuthenticationProvider` собирается из бинов
  `CustomUserDetailsService` + `PasswordEncoder`, любой `AuthenticationException` → единый 401,
  а при неизвестном пользователе провайдер сам выполняет холостую bcrypt-сверку — время ответа
  больше не выдаёт существование username (тайминг-атака закрыта); бин `AuthenticationManager`
  из `SecurityConfig` теперь используется; `CustomUserDetailsService` возвращает record
  `CustomUserDetails` с сущностью `User` внутри (principal); `./gradlew build` проходит
  (19 тестов).
- первая предметная сущность `Client` — «Клиент» (2026-10-27, ветка `feature/client`, по спецификации
  полей): миграция `V3__client.sql` (таблица `clients`, обязательные код KCR (unique) / ИНН / название
  организации, опциональные КПП, внутренний ID/ЛС, тип клиента (enum `ClientType`, varchar + CHECK),
  `kcr_active`/`kcr_blocked` (nullable boolean: null = нет данных), тариф, время от ЕкБ, менеджер,
  спец. признаки `flags varchar(255)[]`, контактное лицо/телефон/email), сущность `Client` +
  `ClientRepository` (`findByKcrCode`, `existsByKcrCode`); пустая заготовка `Person` удалена (часть
  п. 24 §10).
- сущность «Срез состояния передачи документов» (2026-10-27, ветка `feature/client`, по спецификации):
  миграция `V4__document_transfer_snapshot.sql` (таблица `document_transfer_snapshots`: FK на
  `clients`, отчётный период varchar, дата среза DATE, nullable `total_documents` — при повторной
  загрузке без «Всего» наследуется из последнего среза периода при импорте (сервисный слой),
  `not_transferred_documents` NOT NULL + CHECK согласованности счётчиков, составной индекс
  client+period+date), сущность `DocumentTransferSnapshot` + `DocumentTransferSnapshotRepository`
  (динамика по клиенту / клиенту и периоду, последний срез периода); срезы не перезаписываются —
  всегда новая строка; % непереданных в БД не хранится, вычисляется при выдаче.
- зафиксированы требования из ТЗ заказчика и целевой план домена (§11, 2026-10-27): границы MVP,
  бизнес-правила (порог 5%, категории динамики, этапы работы), целевая модель данных, план REST
  API и порядок внедрения.
- HTTP-предпосылки из §11.8 закрыты (2026-10-27, ветка `feature/client`): п. 7 §10 —
  `RestAuthenticationEntryPoint` (единый 401 с телом `ErrorResponse` вместо дефолтного 403);
  п. 22 §10 в части префикса — `/api/v1/**`, `/api/auth` перенесён в `/api/v1/auth`;
  п. 11 §10 — CORS (`CorsConfigurationSource` + свойство `app.cors.allowed-origins`, см. §5).
  Аудит-поля из п. 24 остаются шагу «Операторский цикл» (V5).
- REST CRUD клиентов — шаг 1 §11.8 (2026-10-27, ветка `feature/client`): `GET /api/v1/clients` —
  страница с поиском по коду KCR/ИНН (без учёта регистра) и фильтрами `clientType`/`kcrActive`/
  `kcrBlocked`/`flag` (членство в `flags` через `array_contains`), пагинация с сортировкой по
  whitelist-полям; JPA Specifications (`ClientRepository` расширен `JpaSpecificationExecutor`);
  `GET /api/v1/clients/{id}` — карточка; `GET /api/v1/clients/{id}/snapshots` — история срезов
  по датам (опционально по отчётному периоду) с вычисляемым `percentNotTransferred`;
  `POST /api/v1/clients` — ручное создание карточки (только ADMIN; обязательны код KCR, ИНН,
  название организации; дубль кода KCR → `ClientAlreadyExistsException` → 409; дополняет
  Excel-импорт — upsert импорта обновит созданную запись по коду KCR);
  `PATCH /api/v1/clients/{id}` — только ADMIN (`@PreAuthorize`), семантика «null = не менять»,
  `kcrCode` неизменяем (в DTO отсутствует). DTO: `ClientCreateRequest`, `ClientUpdateRequest`,
  `ClientResponse`, `SnapshotResponse`, `PageResponse` (стабильный контракт страницы вместо
  нестабильной сериализации `Page` Spring Data); `ClientNotFoundException` → 404;
  `MethodArgumentTypeMismatchException` → 400 в `GlobalExceptionHandler`. Колонка `flags` в V3
  переведена с `text[]` на `varchar(255)[]` до коммита ветки: Hibernate рендерит `array_contains`
  как `flags @> cast(array[?] as varchar array)`, а для `text[]` Postgres не подбирает оператор
  `@>`; dev-схема пересоздана применением миграций заново. Тесты: `ClientServiceTest` (12,
  Mockito), `ClientApiIntegrationTest` (2 e2e-сценария: 401-контракт, поиск/фильтры/флаги,
  снапшоты, PATCH и POST по ролям, валидация, 409 на дубль кода; требует PostgreSQL);
  `./gradlew build` проходит (33 теста).
- слой парсинга Excel-импорта — адаптеры реальных выгрузок (2026-10-27, ветка `feature/client`,
  по двум файлам от заказчика: «КЦР_последняя выгрузка_Дубна.xlsx» и «Срез 20.10.26_Дубна.xlsx»):
  зависимость Apache POI 5.5.1; пакет `imports` — `ClientExcelParser` (клиенты) и
  `SnapshotExcelParser` (срезы) выдают командные DTO `ClientUpsertCommand`/`SnapshotCreateCommand`
  (контракт §11.6 — источник данных заменяем на API без изменения потребителя) и `ParseResult`
  (команды + `ParseIssue` с листом/строкой/колонкой/причиной; строки с ошибками в команды не
  попадают). Толерантность к реальным файлам: заголовок ищется в первых 10 строках по
  нормализованным алиасам (регистр, ё, пробелы, включая опечатки вида «Наитменование»,
  «Уникальны обезличинный»); колонка кода KCR — первично по заголовку «Код КЦР» (и его алиасам),
  поиск по содержимому — фолбэк для старого лейаута экспорта (в выгрузке клиентов заголовок
  «Код КЦР» стоит над пустой колонкой, коды — в колонке A без заголовка); паттерн кода
  `^[A-Za-z]{3}\d{5}$` + верхний регистр; ИНН 10/12 цифр, КПП 9 цифр;
  булевы словари («Дейсвующий»/«Не действующий» — с опечаткой источника, «да»/«нет»);
  счётчики — целые, ≥ 0, долг ≤ всего (зеркало CHECK V4); вставленные текстом ошибки Excel
  («#N/A» и др.) трактуются как пустые значения, но строка с ними не считается пустой —
  даёт ошибку строки; дубли кода в файле (клиенты) / в листе-периоде (срезы) — ошибки с номерами
  строк (§11.2); отчётный период среза = имя листа, дата среза — параметр вызова (в файле она
  только в имени); отсутствующая колонка «Всего документов» у срезов даёт null total —
  наследование при применении (§4). В выгрузке клиентов колонки Название/ИНН/КПП/менеджер не
  заполнены, статусные («Статус на …») и долговые колонки не импортируются — срезы берутся из
  отдельного файла. Проверено на обоих реальных файлах: клиенты — 5873 команды, 2 проблемных
  строки (пустой код); срез — 12764 команды, 8 ошибок (по одному «#N/A» на лист + реальные
  дубли ISE83063 в двух листах). Тесты: `ClientExcelParserTest` (9), `SnapshotExcelParserTest`
  (7) — синтетические фикстуры в памяти, воспроизводящие лейауты реальных файлов (реальные
  данные в репозиторий не попадают); `./gradlew build` проходит (49 тестов). Осталось шагом
  3 §11.8: upsert-сервис (без удаления отсутствующих, наследование total, события `IMPORT`)
  и эндпоинты preview/применение.
- п. 8 §10 закрыт (2026-10-28, ветка `feature/auth`): refresh-флоу защищён от гонки — в
  `RefreshTokenService.rotate` чтение токена по хешу переведено на `findByTokenHashForUpdate`
  с `@Lock(LockModeType.PESSIMISTIC_WRITE)` (SELECT … FOR UPDATE) в одной транзакции с пометкой
  ротации и вставкой нового токена; конкурентные `/refresh` с одним токеном сериализуются —
  выдача двух пар токенов из одного невозможна, второй запрос детерминированно видит
  ротированный токен (reuse → отзыв семейства, включая свежий токен победителя; клиент
  перелогинивается). JOIN FETCH из залоченного запроса убран: FOR UPDATE по join блокировал бы
  и строку `users`, создавая окно дедлока с `deleteByUser` при параллельном refresh двух
  разных токенов одного пользователя; пользователь инициализируется в транзакции
  (`Hibernate.unproxy`, OSIV выключен). Тесты: конкурентный сценарий в
  `AuthFlowIntegrationTest` (4 потока × один токен: ровно один 200, остальные 401, токен
  победителя отозван, перелогин работает); `./gradlew build` проходит (50 тестов).
- п. 9 §10 закрыт (2026-10-28, ветка `feature/auth`): очистка просроченных refresh-токенов +
  индекс FK. `@EnableScheduling` на `KcrBackendApplication`; `RefreshTokenCleanupJob`
  (пакет `scheduling/`) по cron `app.cleanup.refresh-token-cron` (общая часть
  `application.yaml`, по умолчанию `0 0 4 * * *`) раз в сутки вызывает
  `RefreshTokenService.deleteExpired()` → новый метод репозитория
  `deleteByExpiryDateBefore(now)` (возвращает число удалённых, job логирует его). Индекс
  `idx_refresh_tokens_user_id` — `@Table(indexes=…)` на `RefreshToken` + миграция
  `V5__refresh_tokens_user_id_index.sql` (dev-БД: применена, индекс проверен). Тесты:
  `RefreshTokenServiceTest` (делегирование), `RefreshTokenCleanupJobTest` (2).
- п. 10 §10 закрыт (2026-10-28, ветка `feature/auth`): `POST /api/v1/auth/logout` — требует
  access-токен (отдельный матчер `authenticated()` в `SecurityConfig` перед permitAll
  `/api/v1/auth/**`), пользователь — из `@AuthenticationPrincipal CustomUserDetails`, отзываются
  все refresh-токены (`AuthService.logout` → `RefreshTokenService.revokeAllForUser` →
  задействован `deleteByUser`), ответ 204; access-токен живёт до истечения срока (stateless,
  блок-листа нет, см. §5). Тесты: `AuthServiceTest`/`RefreshTokenServiceTest` (делегирование),
  e2e-сценарий в `AuthFlowIntegrationTest` (401 без токена, 204 с токеном, оба refresh-токена
  двух сессий мертвы, повторный login работает); `./gradlew build` проходит (56 тестов).
- п. 12 §10 закрыт (2026-10-28, ветка `feature/auth`): антибрутфорс — rate limiting
  `POST /api/v1/auth/login|register` (`AuthRateLimiter` в `security/`, Bucket4j
  `bucket4j_jdk17-core` 8.21.0 + Caffeine-кэш бакетов; token bucket на пару username+IP, IP —
  первый адрес `X-Forwarded-For` либо `remoteAddr`; переполнение → новый
  `TooManyRequestsException` → 429 в едином контракте `ErrorResponse`) и блокировка аккаунта
  после N неудачных попыток (миграция `V6__user_account_lockout.sql`: `users.failed_attempts`
  int NOT NULL DEFAULT 0, `users.locked_until` timestamptz; поля в `User`, порог/длительность —
  `app.security.account-lockout.*`; учёт при загрузке — `CustomUserDetails.isAccountNonLocked()`
  → провайдер отклоняет до сверки пароля, ответ — единый 401; инкремент —
  `AccountLockoutService.registerFailedLogin` в `REQUIRES_NEW`-транзакции, иначе откат
  `@Transactional`-login по 401 стирал бы счётчик; успех сбрасывает счётчик). Параметры —
  `app.security.auth-rate-limit.*` и `app.security.account-lockout.*`, см. §5/§7. Тесты:
  `AuthRateLimiterTest` (2), `AccountLockoutServiceTest` (5), `AuthServiceTest` (делегирование,
  11), e2e в `AuthFlowIntegrationTest`: блокировка до истечения + восстановление (установка
  `locked_until` в прошлое) и 429 при исчерпании бакета (2); `./gradlew build` проходит
  (66 тестов).
- п. 13 §10 закрыт (2026-10-29, ветка `feature/auth`): claims access-токена — subject теперь
  `user.getId()` (username изменяем — токен не должен ломаться при переименовании), добавлены
  `preferred_username` (бывший subject) и `jti` (UUID на каждый токен, задел под блок-лист);
  `email`/`roles` без изменений. `JwtService.extractUsername` → `extractUserId` (subject парсится
  как long), `isTokenValid` принимает `CustomUserDetails` и сверяет id; фильтр грузит
  пользователя по id — `CustomUserDetailsService.loadUserById` (`UserRepository.findById`).
    Access-токены, выданные до изменения (subject = username), после выката невалидны
    (NumberFormatException в фильтре → 401), клиент обновляет пару через `/refresh`;
    refresh-токены не затронуты, при 15-минутном сроке access-токена окно перехода ничтожно.
    Тесты: `JwtServiceTest` (5: round-trip id/claims, уникальность jti, legacy-subject →
    NumberFormatException, истёкший/подделанный токен); e2e-пути фильтра по id покрыты
    существующими сценариями `AuthFlowIntegrationTest` (запросы с access-токеном, logout);
    `./gradlew build` проходит (68 тестов).
- п. 14 §10 закрыт (2026-10-30, ветка `feature/auth`): иерархия исключений сведена к единственному
  доменному `DomainException` + enum `ErrorCode` (имя константы — машиночитаемый код; поля:
  HTTP-статус и сообщение по умолчанию, §6); пакет `exception/base/` и шесть предметных
  исключений (`CredentialsAlreadyExists` и др.) удалены, все точки бросания переведены на коды.
  `ErrorResponse` — `code` + `message` + `timestamp` (ISO-8601 `Instant` вместо epoch-millis);
  `RestAuthenticationEntryPoint` в том же контракте. `DataIntegrityViolationException` в хендлере
  различается по имени констрейнта (Hibernate `getConstraintName`, фолбэк — парсинг сообщения
  драйвера): `uk_users_username`/`uk_users_email`/`uk_clients_kcr_code` → точный код 409, прочее —
  `DATA_CONFLICT` (раньше любое нарушение отвечало «Username or email already taken»). Тесты:
  новый `GlobalExceptionHandlerTest` (6: маппинг кода/статуса/тела, известные и неизвестные
  констрейнты, отсутствие имени, фолбэк по сообщению драйвера), обновлены `AuthServiceTest`,
  `ClientServiceTest`, `AuthRateLimiterTest` (ассерты на `ErrorCode`), e2e-контракт 401 в
  `ClientApiIntegrationTest` (`"code":"AUTHENTICATION_REQUIRED"`, `timestamp` — ISO-строка);
  `./gradlew build` проходит (74 теста).
- п. 23 §10 закрыт (2026-10-30, ветка `feature/auth`): проверка access-токенов переведена
  на resource server Spring Security (`spring-boot-starter-oauth2-resource-server`), рукописный
  `JwtAuthenticationFilter` удалён. `NimbusJwtDecoder` (бин `SecurityConfig`, тот же ключ)
  валидирует подпись и срок — один парсинг на запрос; алгоритм HS256 закреплён явно и в выдаче
  (`JwtService.signWith(key, Jwts.SIG.HS256)`), и в декодере (раньше jjwt выбирал HSxxx по
  длине ключа молча — теперь совпадение сторон гарантировано кодом). `JwtAuthenticationConverter`
  (`security/`): subject → id → пользователь из `loadUserById` через Caffeine-кэш (TTL 30 с,
  максимум 10 000) → `UserAuthenticationToken` с principal `CustomUserDetails` — контроллеры
  и сервисы не изменились; БД выведена из горячего пути. Этим же закрыты п. 20 (загрузка
  пользователя на каждый запрос; debug-лог причины 401 — в `RestAuthenticationEntryPoint`) и
  подпункты 32(а)/(в) (токен удалённого пользователя → `InvalidBearerTokenException` → 401
  вместо 500; парсинг токена один раз вместо 2–3) — из п. 32 остался только catch-all для
  непредвиденных исключений. Entry point подключён и в `oauth2ResourceServer`: без этого
  ошибки bearer-фильтра уходили в дефолтный sendError с пустым телом мимо единого контракта.
  Мёртвые после замены методы `JwtService` (`extractUserId`/`isTokenValid`) удалены. Тесты:
  `JwtAuthenticationConverterTest` (4: конвертация с ролями, legacy-subject, неизвестный
  пользователь, кэш), `JwtServiceTest` переписан под выдачу-only (2), e2e «токен удалённого
  пользователя → 401 с телом контракта» в `AuthFlowIntegrationTest`; `./gradlew build`
  проходит (76 тестов).
- п. 15 §10 закрыт (2026-10-31, ветка `feature/auth`): `BCryptPasswordEncoder` заменён на
  `DelegatingPasswordEncoder` (`PasswordEncoderFactories.createDelegatingPasswordEncoder()`):
  новые хеши записываются с префиксом алгоритма (`{bcrypt}$2a$…`), дефолт остаётся bcrypt —
  само хеширование не менялось, это задел: будущая смена алгоритма (Argon2id и т.п.) — смена
  дефолта кодировщика, без перекладки записанных данных. Существующие хеши без префикса
  матчатся через `setDefaultPasswordEncoderForMatches` (fallback-BCrypt) — БД не тронута,
  миграции не потребовались. Тесты: `SecurityConfigPasswordEncoderTest` (3: `{bcrypt}`-префикс
  encode, матчинг хеша в новом и legacy-формате); `./gradlew build` проходит (79 тестов).
- п. 16 §10 закрыт (2026-11-01, ветка `feature/auth`): нормализация email до валидации —
  компакт-конструкторы record'ов `RegisterRequest` / `ClientCreateRequest` / `ClientUpdateRequest`
  (email/contactEmail: `trim` + blank → null), правило — одно на все три DTO, в
  `common/EmailNormalizer` (пакет `common/` — общий код без зависимостей от слоёв, предвестник
  целевой структуры §11.5). Jackson собирает record через canonical
  constructor — нормализация выполняется при десериализации, до `@Valid`: краевые пробелы больше
  не дают 400 от `@Email`, `@Size(max=255)` проверяет тримнутую длину. Один источник правды:
  `AuthService.normalizeEmail` удалён — сервисы получают уже нормализованное значение (уникальность
  email и запись в БД идут по нему же). Семантика: blank email в register → NULL (как и раньше
  сервисно), в PATCH клиентов blank contactEmail = «не менять» (как null; очистить email пустой
  строкой через PATCH теперь нельзя — поле не отличает blank от отсутствия, опциональность
  очистки — вопрос будущего API). Тесты: `EmailNormalizationTest` (3, конструкторы всех трёх DTO),
  e2e в `AuthFlowIntegrationTest` (register с пробелами → 201 и тримнутый email в БД, дубль по
  нормализованному значению → 409, blank → NULL) и `ClientApiIntegrationTest` (POST с пробелами
  вокруг contactEmail → 201 и тримнутое значение, PATCH blank → «не менять»); `./gradlew build`
  проходит (84 теста).
- п. 27 §10 закрыт (2026-11-02, ветка `feature/auth`): bootstrap первого администратора —
  `AdminBootstrap` (`bootstrap/`, `ApplicationRunner`). Условный режим на каждом старте: если
  пользователей с ролью ADMIN нет (`existsByRole(ADMIN)` — новый метод `UserRepository`),
  создаётся учётная запись из `ADMIN_USERNAME`/`ADMIN_PASSWORD` (пароль — тем же
  `PasswordEncoder`, `{bcrypt}`-префикс; роль ADMIN, email NULL); есть хоть один ADMIN — no-op
  (идемпотентно). Учётные данные пусты: prod — `IllegalStateException` при старте (fail-fast:
  чистый деплой без возможности управления не должен подниматься), dev — WARN и продолжение;
  занятый username — fail-fast в обоих профилях (ошибка конфигурации, текст подсказывает
  выбрать другой `ADMIN_USERNAME`). Для эксплуатации — режим `--create-admin` (тот же раннер,
  опция `ApplicationArguments`): создаёт учётную запись из тех же переменных независимо от
  существующих ADMIN (добавление администраторов) и завершает приложение
  (`SpringApplication.exit`; при работающем инстансе запускать с `--server.port=0`, см. §8).
  Свойства `app.admin.username`/`app.admin.password` (общая часть `application.yaml`,
  `${ADMIN_USERNAME:}`/`${ADMIN_PASSWORD:}` — в dev через `.env`; семантика применения
  в раннере, поэтому prod падает только когда bootstrap действительно нужен), см. §5/§7.
  Проверено на dev-БД: создание с `{bcrypt}`-хешем, завершение после команды, повторный запуск
  → fail-fast «already exists». Тесты: `AdminBootstrapTest` (7: no-op при существующем ADMIN,
  создание с encoded-паролем, dev-skip и prod fail-fast без учётных данных, занятый username,
  forced-режим с существующими ADMIN и без учётных данных); `./gradlew build` проходит
  (91 тест).

- пп. 28–32 §10 закрыты (2026-11-03, ветка `feature/auth`) — вся группа P1 «до первого
  продакшена»:
  - п. 28: пагинация валидируется constraint-аннотациями на параметрах `ClientController`
    (`@Min(0) page`, `@Min(1) @Max(PageLimits.MAX_PAGE_SIZE) size`; встроенная method-validation
    Boot — без `@Validated`), нарушение → 400 `VALIDATION_FAILED` (`HandlerMethodValidationException`
    в `GlobalExceptionHandler` со сводкой по параметрам). Константа `PageLimits.MAX_PAGE_SIZE`
    (100) — в `common/`, под эндпоинты истории §11.4.
  - п. 29: доменные правила формата — в переиспользуемых constraint-аннотациях
    `common/validation/` (`@Inn` — 10 или 12 цифр, `@Kpp` — 9, `@KcrCode` — канонический
    `^[A-Z]{3}\d{5}$`); паттерны — публичные константы валидаторов, парсер импорта
    (`ClientExcelParser`, `ExcelCells.matchesKcrCode` — регистронезависимо, сырые ячейки)
    использует те же правила: источник данных заменяем, правило одно. Нормализация кода KCR
    при записи — `common/KcrCodeNormalizer` (trim + верхний регистр) в компакт-конструкторе
    `ClientCreateRequest`, `@KcrCode` проверяет канонический вид. Ручной POST/PATCH теперь
    принимает 10-значный ИНН (раньше только 12 — расхождение с парсером устранено).
  - п. 30: регистронезависимая уникальность username/email — функциональные unique-индексы
    `idx_users_username_lower`/`idx_users_email_lower` по `lower(...)` (миграция
    `V7__users_case_insensitive_identity.sql`; выбор против `citext` — без
    `CREATE EXTENSION`-привилегий). Запись и поиск — в нижнем регистре
    (`common/UserIdentityNormalizer`): компакт-конструкторы `RegisterRequest`/`LoginRequest`
    (username и email) и `AdminBootstrap` (config-значение минует DTO); email-нормализация
    `contactEmail` клиентов не менялась (только trim). `Admin`/`admin` — один аккаунт,
    вход не чувствителен к регистру. Маппинг 409 дополнен именами новых индексов
    (`uk_*` оставлены для совместимости истории миграций).
  - п. 31: инкремент счётчика блокировки — атомарный bulk-UPDATE
    `UserRepository.registerFailedLogin` (`failedAttempts + 1`, `lockedUntil` — `case` при
    достижении порога, параметры конфигурации передаются вызывающим; read-modify-write над
    сущностью терял инкременты при параллельных неудачных попытках), сброс — условный
    bulk-UPDATE `resetFailedLogins` (чистый аккаунт не затрагивается). `REQUIRES_NEW`
    у `registerFailedLogin` сохранён.
  - п. 32 (остаток — catch-all): `@ExceptionHandler(Exception.class)` → 500
    `INTERNAL_ERROR` в едином контракте, стек — в лог, ответ нейтрален.
    `AccessDeniedException` перебрасывается отдельным хендлером в security-фильтр —
    403 `@PreAuthorize` остался в `ExceptionTranslationFilter`, не превращаясь в 500.
  Тесты: `GlobalExceptionHandlerTest` (10: новые имена индексов, catch-all, rethrow
  AccessDenied), `AccountLockoutServiceTest` переписан под bulk-методы (3),
  `ClientRequestValidationTest` (7: констрейнты и нормализация DTO), e2e в
  `AuthFlowIntegrationTest` (регистронезависимость username/email) и `ClientApiIntegrationTest`
  (`page=-1`/`size=101` → 400, `size=100` → 200, ИНН 10 цифр POST/PATCH, код KCR
  нормализуется/отвергается); `./gradlew build` проходит (101 тест).

- фильтр импорта срезов по отчётному периоду (2026-11-08, ветка `feature/operator-cycle`):
  `reportingPeriod` — обязательный параметр preview/apply срезов; импортируются только листы,
  чьё имя совпадает с выбранным периодом (регистр/пробелы/ё не значимы), многопериодная
  выгрузка грузится по одному периоду за раз; листы других периодов с данными попадают в
  `skippedSheets` отчётов; ни одного совпадения → 400 `IMPORT_PERIOD_NOT_FOUND`; фронтенд —
  поле периода на странице импорта, сброс результатов при смене параметров; тесты
  (`SnapshotExcelParserTest` 12, интеграционные) зелёные (108 тестов).

- переход на package-by-feature для домена «клиенты» (2026-11-08, закрыт вопрос 6 §11.7):
  `clients/` — ClientController, WorklistController, ClientService, StagePolicy, model/
  (Client, ClientType, WorkStage), repository/, dto/, events/ (история + претензии);
  `PageResponse` переехал в `common/`; snapshot-домен остался слоёным до шага «Динамика»
  (перенос `auth` — отдельный рефакторинг). Dev-профиль переведён на БД compose-стенда
  (теперь `kcr-db` общего стенда корня репозитория, localhost:5433/kcr).

- **операторский цикл** — шаги 1 и 5 §11.8 + события IMPORT из хвоста шага 3 (2026-11-08,
  ветка `feature/operator-cycle`, «Блок А» MVP-критериев 7–13):
  - `V8__client_work_fields.sql`: `clients.stage` (WorkStage, default NOT_IN_WORK),
    `assignee_id` FK users, `next_contact_at` DATE, `created_at` timestamptz not null
    (backfill моментом миграции); индексы по assignee и частичный по next_contact_at;
    аудит — `JpaAuditingConfig` + `@CreatedDate` + `@EntityListeners` (закрыта оставшаяся
    часть п. 24 §10);
  - `V9__client_event.sql`: `client_events` — единая история с автором и временем
    (§4); ручные CALL/LETTER_SENT/COMMENT (`POST /api/v1/clients/{id}/events`: CALL требует
    `callResult`, call-only поля отвергаются для других типов, системные типы — только
    сервисом), звонок обновляет `clients.next_contact_at` и может сменить этап (отдельное
    событие STAGE_CHANGED в той же транзакции); `GET` — от новых к старым, пагинация;
  - `V10__claim_sanction.sql`: претензии и санкции (§4), мутации — админ, дублирование
    CLAIM/SANCTION-событиями; чтение — `GET /api/v1/clients/{id}/claims` (обе роли);
  - атомарное взятие — условный bulk-UPDATE `assignAssigneeIfFree` (`WHERE assignee_id IS
    NULL`, §11.2), гонка покрыта тестом; `PATCH /assignment` (админ; `assigneeId: null` —
    освободить, одноцелевая семантика — не null-skip), `PATCH /stage` по правилам StagePolicy
    (решение по вопросу 1 §11.7), `GET /api/v1/worklist/today` (оператору — свои, админу — все),
    фильтры `stage`/`assigneeId`/`unassigned` и сортировка по stage/nextContactAt в списке
    клиентов; `GET /api/v1/users` (админ) — справочник для переназначения;
  - события IMPORT: обе apply-операции импорта пишут по событию на затронутого клиента
    («Импорт клиентов: создан/обновлён», «Импорт срезов (период, срез): не передано N»),
    автор — загружающий админ; пересчёт категорий остаётся шагу «Динамика»;
  - фронтенд `client/kcr-frontend`: страница «Сегодня» (/today), блок работы в карточке
    (взять/этап/переназначение), лента истории + форма события (звонок с результатом,
    договорённостью, сроками, ссылкой на запись и сменой этапа), претензии/санкции, фильтры
    этапа и ответственного в списке, русские подписи справочников (`src/labels.js`);
  - справочники CallResult/ClaimStatus/SanctionStatus приняты (закрыт вопрос 3 §11.7);
    новые коды ошибок: `CLIENT_ALREADY_TAKEN`, `USER_NOT_FOUND`, `STAGE_CHANGE_FORBIDDEN`,
    `EVENT_TYPE_NOT_ALLOWED`, `EVENT_FIELD_NOT_ALLOWED`, `CALL_RESULT_REQUIRED`,
    `CLAIM_NOT_FOUND`, `SANCTION_NOT_FOUND`;
  - тесты: `ClientEventServiceTest` (9), `ClaimServiceTest` (8), `ClientServiceTest` +
    10 (take/assignment/stage), `OperatorCycleIntegrationTest` (2, включая гонку взятия),
    `ClaimApiIntegrationTest`, IMPORT-события в `ImportApiIntegrationTest`, справочник
    пользователей; `./gradlew build` проходит (139 тестов).

- **динамика срезов и единый список на обзвон** — шаги 2 и 4 §11.8 (ветка `feature/call-list`,
  слит в develop 2026-11-19; миграция `V11__snapshot_dynamics_and_call_list.sql`):
  - `V11`: колонки `document_transfer_snapshots.dynamics_category` (enum DynamicsCategory)
    и `previous_not_transferred`, таблица `call_list_items` (единый закреплённый список на обзвон);
  - `snapshots/DynamicsService`: детерминированный расчёт 7 категорий динамики (§11.2) и
    сводной долговой информации `ClientDebtInfo`; расчёт и сохранение динамики при импорте срезов
    (`SnapshotImportService`);
  - `clients/WorklistService` и `WorklistController`:
    - `POST /api/v1/worklist/preview` (только ADMIN): предпросмотр списка клиентов с фильтрацией
      по долговой информации (наличие долга, minDebt), проценту непереданных (порог 5% по ТЗ)
      и низкой динамике (`UNCHANGED_OR_GROWING`, `PERSISTENT`);
    - `POST /api/v1/worklist/generate` (только ADMIN): фиксация отобранных клиентов в единый
      список на обзвон для всех операторов; клиенты на этапе `NOT_IN_WORK` автоматически
      переводятся в этап `IN_POOL` с системной записью в истории клиента;
    - `GET /api/v1/worklist/call-list` (ADMIN и OPERATOR): получение единого закреплённого списка;
    - `DELETE /api/v1/worklist/call-list` (только ADMIN): очистка списка;
  - фронтенд `client/kcr-frontend`: страница «Список на обзвон» (`/call-list`) с вкладками
    закреплённого списка и панели фильтрации/предпросмотра для администратора, бейджи динамики
    (`DynamicsBadge`), кнопка «Взять в работу» для операторов прямо из закреплённого пула;
  - тесты: `DynamicsServiceTest` (9), `WorklistServiceTest` (4), `WorklistControllerTest` (4);
    на момент сдачи прогонялись юнит-тесты, полная сборка с интеграционными — нет.

- единый compose-стенд и контейнеризация фронтенда (2026-11-08, 75488e2): корневой
  `docker-compose.yml` (name `kcr`: db/app/ml/frontend, volume `kcr-backend_pgdata` сохранён),
  фронтенд собран в образ nginx — статика SPA + прокси `/api/v1/ai/**` → ml, `/api/v1/**` → app
  (§8). Композ из `server/kcr-backend` и `ml/` удалён, секреты — в корневом `.env`.

- ИИ-помощник (2026-11-08, ветка `feature/ai-agent`, PR #9): сервис `ml/` (Python/FastAPI:
  аутентификация по токенам бэкенда, read-only `DataSourcePort` поверх REST, use cases UC-1…UC-5,
  70 тестов) и AI-страницы фронтенда (чат `/ai`, аналитика, приоритизация, сводка в карточке,
  экспорт xlsx). Этим закрыт вопрос 5 §11.7 (LLM живёт в `ml/`), шаг 6 §11.8 реализован вне этого
  бэкенда; бэкенд трафик ИИ не проксирует. Ограничения — п. 41, 47 §10 (42 и 55 закрыты 2026-12-03).

- package-by-feature для всех доменов (2026-11-08, ветка `refactor/package-by-feature`, PR #10):
  `auth/`, `users/` (выделен из auth: справочник + `AdminBootstrap`), `snapshots/`,
  `common/error/`; тесты перенесены зеркально (итог — дерево §3, зависимости доменов — там же).

- лимит файла импорта (2026-11-19, e57b8a3): nginx-прокси `client_max_body_size 20M`, бэкенд
  `max-file-size=10MB` / `max-request-size=15MB`, `MaxUploadSizeExceededException` → 400
  `VALIDATION_FAILED` в едином контракте (проверено живьём 2026-11-28: файлы 11 и 16 МБ дают
  корректный 400 с JSON), на фронте ограничение 10 МБ до отправки.

- батчевый импорт (2026-11-21, 695b26c; на 2026-11-28 в `origin` не запушен): `saveAll` вместо
  построчных save, `hibernate.jdbc.batch_size=50` + `order_inserts`/`order_updates`, миграция
  `V12` — sequence-ы с шагом 50 вместо IDENTITY для трёх таблиц (IDENTITY заставлял Hibernate
  делать flush после каждой вставки); срезы для предпросмотра и закреплённого списка читаются
  одним запросом по набору клиентов. Проверялись только юнит-тесты: интеграционные после этого
  падали (8 из 157) — `V12` оставила старый IDENTITY включённым (исправлено 2026-11-28, следующая
  запись).

- п. 38 §10 закрыт (2026-11-28, ветка `fix/id-generators`): у `clients`, `client_events` и
  `document_transfer_snapshots` остался один генератор id. Миграция `V13__identity_to_sequences.sql`:
  `DROP IDENTITY`, `DEFAULT nextval('<таблица>_seq'::regclass)` (сырой INSERT без id берёт значение
  из той же sequence и не пересекается с пулом Hibernate), `OWNED BY` (sequence привязана к колонке),
  пересинхронизация `setval(GREATEST(MAX(id), last_value))` на существующих базах. Попутно найдено,
  что `V12` падала на пустой таблице (`setval(…, 0)` вне диапазона при `MINVALUE 1`) — чистая база
  не поднялась бы; поскольку миграция ещё не опубликована, она отредактирована на месте с
  разрешения владельца проекта (`MINVALUE 0` у трёх sequence), в dev-БД контрольная сумма обновлена
  (эквивалент `flyway repair`, §7). Миграции репетировались в отдельной временной базе: чистая БД
  (V1–V13), апгрейд с данными от двух генераторов (sequence впереди identity и наоборот), апгрейд
  через прежнюю редакцию `V12`. Тесты: `IdGenerationIntegrationTest` (4: у трёх колонок нет
  IDENTITY и стоит `nextval`-default; чередование сырых INSERT и вставок Hibernate через границу
  пула — по 105 id на таблицу без конфликтов; тест транзакционный, строк в общей БД не оставляет).
  В `ClientApiIntegrationTest` уборка `DELETE … LIKE 'ITE%'` задевала реальные коды KCR (в dev-БД
  есть `ITE28142` и `ITE91412`: FK на срезы не давал удалить, а без FK уборка стёрла бы чужие
  карточки) — теперь удаляются только клиенты, созданные самим тестом, по id. `./gradlew build`
  проходит (161 тест).

- комментарии в коде удалены (2026-11-28, ветка `fix/id-generators`): 186 комментариев в 72 файлах
  `src/main/java` и `src/test/java` (Javadoc, `//`, `/* */`), устаревший комментарий в
  `application-dev.yaml` и 8 пояснений в `Dockerfile` (директива `# syntax=` сохранена — это не
  комментарий); проверено, что набор токенов кода не изменился. Причины, которые несли комментарии,
  описаны в этом файле (§4, §5, §9, §11); порядок сборки образа и `JAVA_OPTS` перенесены в §8.
  Запрет комментариев и список исключений, которые не редактируются (применённые миграции
  `V1`–`V12`, `gradlew`, `.env.example`, `.gitignore`), — AGENTS.md §2. Код `ml/` и
  `client/kcr-frontend` не затронут.

- полное ревью и синхронизация документации (2026-11-28): найденные проблемы внесены в §10
  как пункты 38–63 (по всем трём сервисам монорепо), разделы §1–§9 и §11 приведены в соответствие
  с кодом.

- п. 39 §10 снят (2026-11-28): его посылка — в реальной выгрузке срезов нет колонки «Всего
  документов» — оказалась неверной; код парсинга и отправки не менялся. Проверено на реальном
  файле «Срез 20.10.26_Дубна.xlsx»: на всех четырёх листах колонка D называется «документов всего»
  и заполнена в каждой строке (3419 / 2928 / 3021 / 3404 строк), алиас есть у парсера с 2026-10-27
  (`SnapshotExcelParser.Field.TOTAL_DOCUMENTS`, тест `importsOnlySheetsOfSelectedPeriod`).
  Живой прогон файла через `POST /import/snapshots/preview`: «1 кв 2026» — 2925 строк, «2 кв 2026» —
  3020, `totalInFile`/`totalResolved` заполнены у всех; проблемы — по одной строке `#N/A` на лист
  и дубль `ISE83063` в «1 кв 2026». В dev-БД те же срезы (2925 + 3020, пустых итогов нет, значения
  совпадают с колонками D/E файла — судя по числам и значениям, она загружена этой же выгрузкой,
  а не сгенерирована), и
  `POST /worklist/preview` с `minUntransferredPercent = 5` возвращает 1254 из 1330 должников,
  доля неизвестна у 0. Откуда взялась ошибка ревью: запись от 2026-10-27 («отсутствующая колонка …
  даёт null total») описывает устойчивость парсера к файлу без колонки, а интеграционный фикстур
  `ImportApiIntegrationTest.snapshotWorkbook` смоделирован по такому файлу — это прочли как
  свойство реальной выгрузки. Остаток пункта (предупреждение «доля неизвестна у N клиентов» для
  файлов без итога) перенесён в п. 52(ж) §10, вопрос 7 §11.7 снят. На свежей базе порог 5%
  действительно не работает — по причине п. 40 (все клиенты — «новички»), проверено живьём, см. там.

- трафик kcr-ml — только через бэкенд (2026-11-28, домен `ai/`): nginx фронтенда маршрутизирует
  весь `/api/v1/**` в бэкенд, kcr-ml наружу не опубликован (в compose — две сети, `edge` и
  `core`; nginx физически не достаёт до ml и БД), аутентификацию, роль и права проверяет только
  бэкенд. Новый домен `ai/` (§3): `AiProxyController` — whitelist REST-маршрутов kcr-ml
  (аналитика, brief, prioritize, export/xlsx, POST /chat/ticket; неизвестный маршрут — 404
  `RESOURCE_NOT_FOUND`; `prioritize`/`export` — только ADMIN), `AiProxyService` + `MlServiceClient`
  (RestClient и `java.net.http.WebSocket` поверх одного JDK HttpClient; ответ kcr-ml, включая
  бинарный xlsx, и его ошибки пробрасываются как есть), relay WebSocket-чата
  (`AiChatRelayHandler` + `AiChatLink`, `AiChatHandshakeInterceptor` открывает соединение с
  kcr-ml до upgrade; зависимость `spring-boot-starter-websocket`); одноразовый ticket чата
  (`POST /api/v1/ai/chat/ticket`, 256 бит, живёт 30 секунд, привязан к access-токену,
  `ChatTicketService` + `ChatTicketBearerTokenResolver`) — access-токен больше не попадает
  в query-строку и логи; внутренний сервисный токен `ML_INTERNAL_TOKEN` (`app.ml.internal-token`,
  ≥ 32 байт, fail-fast), `app.ml.base-url`/`connect-timeout-ms` 3000/`read-timeout-ms` 240000,
  отказ связи — 503 `AI_SERVICE_UNAVAILABLE` (п. 47 §10 частично закрыт). kcr-ml больше не
  проверяет JWT: `AUTH_JWT_SECRET`, PyJWT и CORS у него убраны, добавлен `AUTH_INTERNAL_TOKEN`
  (детали — ARCHITECTURE.md kcr-ml). Тесты: `ChatTicketServiceTest` (4), `AiProxyIntegrationTest`
  (10), `AiChatRelayIntegrationTest` (5) — 19 новых тестов, 3 новых класса; заглушка kcr-ml —
  MockWebServer.

- импорт Excel: предпросмотр срезов без N+1, лог причины «непрочитаемого» файла, замеры парсеров
  (2026-11-28): закрыты подпункты 49(г) и 51(в) §10. `SnapshotImportService.preview` наследует итог
  для строк без колонки «документов всего» одной батчевой выборкой истории — общим с `apply`
  `loadHistory`, и только для клиентов, у которых итога в файле нет (при наличии колонки история не
  читается вовсе); предпросмотр стал `@Transactional(readOnly = true)` (одна сессия, как у `apply`);
  построчный `resolveTotal` и оставшийся мёртвым
  `findFirstByClientIdAndReportingPeriodOrderBySnapshotDateDescIdDesc` удалены. Исключение парсера
  при `IMPORT_FILE_UNREADABLE` логируется: WARN — класс и сообщение одной строкой (без стека, чтобы
  содержимое файла не попадало в логи), полный стек — DEBUG. Тесты: `SnapshotImportServiceTest`
  (3, Mockito), всего 183. Код самих парсеров (`ExcelCells`, `ClientExcelParser`,
  `SnapshotExcelParser`) не менялся: замечаний, меняющих поведение, нет; стоимость чтения —
  объектная модель POI, а не код парсеров (п. 64 §10). Замеры на реальных выгрузках (одноразовый
  стенд вне репозитория): «КЦР_последняя выгрузка_Дубна.xlsx» — 2,4 МБ, 5 877 строк × 66 колонок,
  53% непустых ячеек — формулы; текущий парсер — ~1,9 с, 293–323 МБ удержанной кучи, пик 447 МБ
  в куче 512 МБ; «Срез 20.10.26_Дубна.xlsx» — 0,3 МБ, ~0,2 с на лист, 71 МБ; вывод стабилен между
  прогонами (команды/проблемы: клиенты 5873/2, листы «весь 2025 год» 3416/3, «1 кв 2026» 2925/3,
  «2 кв 2026» 3020/1, «3 кв 2026» 3403/1), в шапках нет NBSP, переносов и крайних пробелов.

- стенд: описание запуска приведено в соответствие с кодом (2026-11-28), поведение сервисов не
  менялось. Комментарий в `docker-compose.yml` о создании первого админа исправлен (`AdminBootstrap`
  создаёт его, когда нет ни одного ADMIN; закрыт подпункт 59(е) §10). `JAVA_OPTS` передаётся в
  контейнер `app` из корневого `.env` (прежде — только через `-e` вне compose). У kcr-ml добавлен
  `.dockerignore` (прежде в контекст сборки уходили `.venv` — около 181 МБ — и локальный `.env`), в
  `.dockerignore` бэкенда добавлены `.env` и `.idea/`. Шаблоны `.env.example` (корневой и бэкенда)
  дополнены, корневой README (инструкция запуска; до этого существовал только на `main`) скачан в
  ветку и исправлен: добавлен обязательный `ML_INTERNAL_TOKEN`, убрано неверное «общий секрет для
  backend и AI-сервиса», добавлены адреса сервисов и раздел о проблемах запуска. Открытые
  подпункты п. 59 (CI, healthcheck/`restart`, фиксация образов, параметр JDBC URL) не трогались.

- пункты ревью 40, 41, 42, 43, 44, 48, 54, 55, 57 и 63 (2026-12-03, ветка
  `fix/arch-review-p40-63`): полностью закрыты пп. 42, 43, 55 и 57, частично — 40, 41, 44, 48,
  54 и 63 (остатки — в пунктах §10). Динамика: правило `DynamicsService` переписано на сравнение
  в пределах отчётного периода (формулировка — §4), при импорте история каждого затронутого
  клиента сортируется по дате и пересчитывается целиком (обновляются только изменившиеся строки,
  одна батчевая запись); срез с датой раньше `clients.created_at` больше не «новичок»
  (`monthsBetween` не клэмпит отрицательные месяцы). Контракт ошибок: 403 `ACCESS_DENIED`
  (`RestAccessDeniedHandler`), 405 `METHOD_NOT_ALLOWED`, 415 `UNSUPPORTED_MEDIA_TYPE` (в т.ч.
  не-multipart-тело в multipart-эндпоинте), multipart без части `file` — 400
  `IMPORT_FILE_REQUIRED`, 401 с заголовком `WWW-Authenticate: Bearer` (§6).
  Операторский цикл: события — только своему клиенту (админ — любому, иначе 403), `take` — только
  `IN_POOL` без ответственного (новый код `CLIENT_NOT_IN_POOL`, 409), при взятии этап
  автоматически `FIRST_CALL` и два события (§11.4). Bulk для kcr-ml: `GET /api/v1/snapshots`
  по набору id и периоду (до 500 id за запрос), ответы аналитики и `prioritize` несут
  `scanned`/`truncated` (§11.4). Прочее: `recordUrl` — `@Pattern` http(s) (п. 48), экранирование
  `\`/`%`/`_` в поиске клиентов и фильтре списка, валидация `WorklistFilterRequest`, записи
  правок комментариев и цепочки статусов в `ClaimService` (п. 63), бизнес-зона
  `app.business-zone` + `Clock` (п. 54). В kcr-ml: свой классификатор динамики удалён
  (категория и `previousNotTransferred` берутся из `SnapshotResponse`), русские подписи `reasons`,
  `in_work` = «есть ответственный или рабочий этап», нейтрализация формул в экспорте xlsx,
  `BUSINESS_ZONE`/`BACKEND_CONCURRENCY` — его ARCHITECTURE.md.
- в импорте клиентов появилась необязательная колонка «Дата начала работы» (2026-12-03): алиасы —
  «Дата начала работы с КЦР», «Дата начала сотрудничества»; значением может быть ячейка Excel
  с датным форматом либо текст DD.MM.YYYY / D.M.YYYY / YYYY-MM-DD / DD/MM/YYYY со строгой проверкой
  календаря («31.02.2026» — ошибка, а не перенос на март); пустая ячейка и отсутствие колонки дают
  null без замечаний, невалидное значение — ParseIssue («Work start date …») и строка в команды
  не попадает; дата пока только парсится в `ClientUpsertCommand`, на клиенте не хранится.
- колонка с заголовком «Код КЦР» (и её алиасами) стала первичным источником кодов KCR (2026-12-03):
  она используется, если в выборке строк есть хоть одно значение, — без требования совпадения с
  паттерном (раньше нужен был хотя бы один код, иначе парсер угадывал колонку по содержимому);
  поиск по содержимому остался только для старого лейаута экспорта (коды в колонке A без
  заголовка, «Код КЦР» пуст); невалидные коды под заголовком теперь дают построчное
  «Value … does not look like a KCR code» вместо листового «KCR code column not found».

- импорт срезов отвязан от названия листа (2026-12-03): выгрузка срезов гарантированно содержит
  один лист, поэтому импортируется единственный лист файла независимо от его имени; отчётный
  период и дата среза — то, что вводит администратор при импорте (параметр `reportingPeriod`
  обязателен, хранится как введённый, `strip`; решение пользователя — период остаётся полем, а не
  именем листа); листов в файле не ровно один → 400 `IMPORT_SINGLE_SHEET_REQUIRED` (заменил
  `IMPORT_PERIOD_NOT_FOUND` — подбор листа по имени больше не нужен); `skippedSheets` удалён из
  отчётов preview/apply; подсказка поля периода больше не связывает его с именем листа.

- импорт переведён на сессии загрузок (2026-12-03, ветка `feature/import-staging`, не слито в
  develop): стадия 1. Предпросмотр (`POST /api/v1/import/clients|snapshots/preview`) разбирает файл
  один раз и в одной транзакции сохраняет сессию (`import_session`, миграция `V14`), строки
  (`import_row` — команда или ошибка разбора, `payload` jsonb) и сам файл (`import_session_file`);
  подтверждение — по id сессии (`POST …/sessions/{id}/apply`): блокировка строки, проверка статуса
  (повторное подтверждение — 409 `IMPORT_SESSION_ALREADY_APPLIED`, отозванная — 409
  `IMPORT_SESSION_REJECTED`), план перестраивается по текущей базе, расхождение с сохранённой
  классификацией — 409 `IMPORT_SESSION_STALE` без записи (после «Пересчитать превью» —
  `POST …/refresh` — подтверждают заново); отзыв удаляет строки и файл сразу; события `IMPORT`
  пишет подтверждающий (номер загрузки в комментарии). Применение по файлу (`POST
  /api/v1/import/clients`, `POST /api/v1/import/snapshots`) и record'ы preview/report удалены;
  фронтенд: `ImportPage` работает с сессией (карточка `ImportSessionView` с постраничными строками
  и действиями по статусу), новая страница «История загрузок» (`/import/sessions`) с фильтрами по
  статусу и «Мои загрузки». Хеш файла `file_sha256` — `varchar(64)`, а не `char(64)` из задачи:
  Hibernate при `ddl-auto=validate` отклоняет CHAR-колонку для обычного String (PostgreSQL отдаёт
  её как `bpchar`). Осталось на стадии 2–3: определение повтора файла по хешу с
  предупреждением (`duplicate_session_id` зарезервирован), настоящий расчёт различия полей клиентов
  (`UNCHANGED`, события `IMPORT` только при реальных изменениях — п. 50 §10) и автоотклонение
  устаревших превью, retention файлов и строк применённых сессий — п. 65 §10.

- правка проблемных строк в предпросмотре загрузки (2026-12-04, ветка `feature/import-staging`,
  не слито в develop): заказана пользователем как дополнение к работе по сессиям загрузок, между
  её стадией 1 и стадией 2. Проблемную строку (`ISSUE`/`SKIPPED`/`UNMATCHED`) сессии в статусе
  `PREVIEWED` можно исправить прямо из предпросмотра: `PUT /api/v1/import/sessions/{id}/rows/{rowId}/client`
  (тип `CLIENTS`, тело `ImportClientRowRequest`) и `PUT …/rows/{rowId}/snapshot` (тип `SNAPSHOTS`,
  тело `ImportSnapshotRowRequest`), только `ADMIN`. Запрос заменяет команду строки (`payload`),
  строка переклассифицируется по текущей базе тем же `plan`, что и предпросмотр (для одной
  команды), — обновляются `action`, `kcr_code`, `target_client_id`, `resolved_total`, `message`,
  адрес ошибки разбора сбрасывается, счётчики сессии пересчитываются, `previewed_at` не меняется
  (правка — не пересчёт); ответ — обновлённый `ImportRowResponse`, теперь с `id`, `clientCommand`,
  `snapshotCommand`. Валидация — те же правила формата, что при разборе файла: код KCR по
  `KcrCodeValidator.REGEX`, ИНН (10 или 12 цифр, если заполнен), КПП (9 цифр, если заполнен);
  у срезов — целые неотрицательные счётчики, `notTransferredDocuments` обязателен и не больше
  `totalDocuments` (400 `IMPORT_ROW_COUNTS_INVALID`), нарушение формата полей — 400
  `VALIDATION_FAILED`; пустые строки сохраняются как null, код KCR обрезается и приводится к
  верхнему регистру; дату среза и отчётный период срез берёт из сессии, не из запроса. Код KCR
  не должен совпадать с кодом другой строки той же сессии — 409 `IMPORT_ROW_KCR_CODE_DUPLICATE`
  (иначе применение сессии упрётся в дубликат). Новые коды ошибок: `IMPORT_ROW_NOT_FOUND` (404 —
  строки нет в этой сессии), `IMPORT_ROW_NOT_EDITABLE` (409 — действие не в редактируемом наборе
  либо тип эндпоинта не совпал с типом сессии), `IMPORT_ROW_KCR_CODE_DUPLICATE` (409),
  `IMPORT_ROW_COUNTS_INVALID` (400); применённая/отозванная сессия — те же 409, что у apply.
  Код: `ImportSessionService.updateClientRow`/`updateSnapshotRow` (блокировка строки и проверка
  статуса как у apply/refresh, через `lockedSession`), `ImportRowService.rewriteRow` (две
  перегрузки), `ImportRowRepository.findBySessionIdAndId` и
  `existsBySessionIdAndKcrCodeAndIdNot`, request-record'ы
  `imports/dto/ImportClientRowRequest`
  и `imports/dto/ImportSnapshotRowRequest`, методы контроллера `ImportSessionController`;
  фронтенд — кнопка «Изменить» и инлайн-форма `ImportRowEditForm` на проблемных строках панели
  предпросмотра (`ImportSessionView`). Тесты: интеграционные сценарии в
  `ImportApiIntegrationTest`, юнит-тесты `rewriteRow` в `ImportRowServiceTest`. Ограничения —
  п. 66 §10: правка не логируется (кто/когда/что изменил — не сохраняется, прежний `payload`
  затирается, исходные значения остаются только в скачиваемом файле); потерю значений строк,
  отброшенных парсером (`ISSUE`), закрыло следующее изменение хроники.

- значения строк, отброшенных при разборе, сохраняются в staging (2026-12-04, ветка
  `feature/import-staging`, не слито в develop): заказано пользователем — «в меню изменения
  должны сохраняться все данные по клиенту, только необходимое к изменению поле остаётся
  пустым»; закрывает часть (б) п. 66 §10. Парсеры (`ClientExcelParser`, `SnapshotExcelParser`)
  прикрепляют к каждой построчной ошибке разбора частично заполненную команду строки файла:
  все значения, кроме отбракованного поля (оно null). `ParseIssue` получил пятый компонент
  `partialCommand` (`Object` — `ClientUpsertCommand` или `SnapshotCreateCommand`); конструктор
  с четырьмя аргументами оставлен для ошибок уровня листа (нет строк с данными, не найдены
  заголовок или колонка) — у тех команды нет. `ImportRowService.addIssueRows` сохраняет
  частичную команду как `payload` строки `ISSUE` и заполняет её `kcr_code` (если код валиден);
  такие строки по-прежнему никогда не применяются и не перепланируются: `readClientCommands`,
  `readSnapshotCommands` и приватный `commandRows` (используется проверкой устаревания и
  refresh) пропускают строки с действием `ISSUE`; `toResponses` отдаёт сохранённую команду как
  `clientCommand`/`snapshotCommand` и для строк `ISSUE`, поэтому форма правки
  (`ImportRowEditForm`) предзаполнена и пустым остаётся только отвергнутое поле, а исходное
  неверное значение видно в тексте проблемы в заголовке формы. Два сознательных исключения:
  у дублей кода KCR команда полная (парсер не знает, какая из строк ошибочна); в правиле «не
  переданных документов больше, чем всего» сохраняются оба счётчика (парсер не знает, какой из
  них неверен) — ради этого `SnapshotCreateCommand.notTransferredDocuments` сменён с `int` на
  `Integer` («не передано» может быть пустым в частичной команде; в валидной команде оно всегда
  есть). Проверка дубля кода при правке строки игнорирует строки `ISSUE`:
  `ImportRowRepository.existsBySessionIdAndKcrCodeAndActionNotAndIdNot` (вызывается с
  `ImportRowAction.ISSUE`) заменила `existsBySessionIdAndKcrCodeAndIdNot` — строки `ISSUE`
  никогда не применяются и не должны блокировать «спасение» одной строки из группы дублей.
  Фронтенд не менялся. Часть (б) п. 66 §10 закрыта, часть (а) остаётся открытой: правки
  по-прежнему не логируются. Тесты расширены.

- проблемные поля заполняются значением из файла и подсвечиваются (2026-12-04, вечер; ветка
  `feature/import-staging`, не слито в develop): `ParseIssue` получил карту `problemFields` —
  «поле команды → текст ячейки как в файле» (пустая строка для пустой ячейки) со всеми
  отбракованными полями строки файла; её заполняют оба парсера (код KCR, ИНН, КПП, тип клиента,
  «действует»/«заблокирован», дата начала работы; счётчики срезов; у дублей кода — `kcrCode`).
  `payload` `ISSUE`-строки стал обёрткой `{"command": …, "problemFields": …}` — записи
  промежуточной сборки с «голой» командой читаются по-прежнему. В ответе строк появилось поле
  `problemFields`. Форма правки подставляет значение из файла в отбракованное поле, выделяет
  такие поля (`.field-problem`) и подписывает «Значение из файла: «…»» / «В файле поле пустое»;
  у селектов и поля даты сырое значение видно только в подсказке. Сохранение правки
  `ISSUE`-строки снимает остальные `ISSUE`-строки той же строки файла (тот же лист и номер;
  `findBySessionIdAndSheetAndExcelRowAndActionAndIdNot`) — раньше вторая проблема той же строки
  навсегда получала `IMPORT_ROW_KCR_CODE_DUPLICATE`.

- приоритизация стала вторым способом составления списка на обзвон, обзвон и реестр переведены
  на общие примитивы (2026-12-05, фронтенд `client/kcr-frontend`): страница «Приоритизация
  клиентов» (`/ai/prioritize`, `AiPrioritizePage`) удалена, её функциональность (свободный
  запрос → чипы критериев + список с баллами и причинами + экспорт в xlsx) без изменений живёт
  в компоненте `PrioritizePanel` (`pages/CallListPage`) как режим «По описанию» админ-вкладки
  «Составить список» страницы «Подбор клиентов» (`/call-list`) — переключатель
  «По фильтрам» | «По описанию»; результат приоритизации закрепляется той же кнопкой
  «Составить список (N клиентов)»; старый маршрут — админ-редирект на `/call-list`,
  открывающий «Составить список» в режиме «По описанию»; бэкенд и контракт с kcr-ml
  не менялись. Режим «По фильтрам» — семь простых полей: тип клиента, категория динамики,
  чекбокс «Только низкая» (динамика; прежде поле называлось «Динамика низкая»), «Только
  с долгом» и минимальный долг (в документах), нижний и верхний пороги доли непереданных;
  строка поиска — над панелью. Закрепление приоритизированной выборки: ответ ИИ несёт только
  коды KCR, поэтому фронтенд резолвит каждый код в id клиента через поиск реестра
  (`GET /api/v1/clients?search=<код>`, один запрос на код, точное совпадение по `kcrCode`) и
  закрепляет список через `POST /api/v1/worklist/generate` с `clientIds` и пустыми фильтрами
  (закрепляются ровно эти клиенты); если код не найден, закрепление отказывается с сообщением.
  Осознанные ограничения: число поисковых запросов равно размеру выборки (10/20/50); бэкенд
  при сохранении пересортировывает закреплённый список по долгу, так что порядок приоритизации
  в нём не сохраняется; то и другое зафиксировано в новом п. 67 §10. Страница обзвона
  рестайлена по образцу реестра (`/clients`):
  над закреплённым списком — полоса статистики (в работе / свободны / кто и когда составлял),
  тот же компонент `Tabs`, полоса фильтров (поиск, переключатель «Фильтры», кнопка
  «Предпросмотр списка»), таблица в карточке с сортировкой по заголовкам и пагинацией на
  клиенте (API отдаёт список целиком); у составления появился фильтр «Макс. % непереданных» —
  бэкенд принимал `maxUntransferredPercent` и раньше; оператор по-прежнему видит только
  закреплённый список (без вкладок). Закрепление отправляет ровно тот запрос, по которому
  сделан предпросмотр (в режиме приоритизации — ровно `clientIds` показанной выборки; раньше
  `CallListPage.handleGenerate` отправлял текущее состояние фильтров, тогда как кнопка
  принадлежала предпросмотру, который любое изменение фильтров уже сбрасывало) — закрывает
  (б) п. 52 §10. Повторно используемые куски реестра вынесены в общие примитивы без
  визуальных изменений: `components/ui/` — `SortableTh`, `SegmentBar`, `SearchField`,
  `FiltersToggle`, `SelectField`; `styles/ui/filters.css` (классы `.filters`, `.filters-bar`,
  `.filters-panel`, `.filters-actions`, `.search-field`, `.filters-toggle`, `.filters-count`)
  и `styles/ui/stats.css` (`.stats-band`, `.stat`, …); страничные `ClientsFilters.css` и
  `ClientsStats.css` реестра удалены.

- отбор «по описанию» переведён на общий с фильтрами конвейер списка на обзвон, фильтр расширен
  шестью полями (2026-12-06): kcr-ml больше не сканирует клиентов, не считает балл приоритета
  и не отдаёт топ-N с пояснениями — он только извлекает из свободного запроса критерии отбора;
  ответ ml фронтенд без изменений отправляет как тело `POST /api/v1/worklist/preview` и затем
  `POST /api/v1/worklist/generate`, так что режим «По описанию» отбирает тем же путём, что «По
  фильтрам», — по всей базе, без лимита на число клиентов (лимит `AI_MAX_SCAN_CLIENTS` (500)
  ~~больше не касается приоритизации — остался у аналитики и экспорта отчётов~~; с 2026-12-07
  кап снят и у аналитики с экспортом — см. запись ниже, п. 41 §10 закрыт).
  `WorklistFilterRequest` получил в конец шесть полей (`null` или пустой список — условие не
  применяется): `clientTypes`, `excludeClientTypes`, `dynamicsCategories` — списки
  соответствующих енамов (тип клиента входит / не входит в список — клиент без типа (`NULL`)
  не исключается; категория динамики из `ClientDebtInfo` входит в список — клиент без категории
  не проходит, а если заданы и одиночный `dynamicsCategory`, и `dynamicsCategories`, применяются
  оба условия), а также `inWork` (`true` — есть ответственный или этап не `NOT_IN_WORK`/
  `IN_POOL`, то же определение, что свойство `in_work` в ml; `false` — точное отрицание),
  `assigned` (ответственный задан / не задан) и `nextContactOverdue` (`true` — `nextContactAt`
  задан и не позже бизнес-сегодня; `false` — не задан или позже); прежние одиночные
  `clientType`/`dynamicsCategory` остались для формы фильтров. Расчёт «сегодня» вынесен в новый
  `clients/BusinessDateService.today()` — единственное место расчёта по бизнес-зоне
  (`app.business-zone`, §7); `ClientService.findDueToday` зовёт его. Контракт ИИ:
  `POST /api/v1/ai/prioritize` (админ; `AiProxyController` пересылает запрос и ответ как есть) —
  запрос `{ "prompt": "<1..2000>" }` (поле `limit` удалено), ответ `{ "criteria": { … } }`
  с девятью полями — те шесть плюс `minUntransferredPercent`, `maxUntransferredPercent`,
  `hasDebt`; имена и набор полей совпадают с полями `WorklistFilterRequest` (это контракт между
  ml, бэкендом и фронтендом), ключи со значением `null` в ответе отсутствуют, возможен
  `{ "criteria": {} }`. На фронтенде режим «По описанию» — форма запроса и карточка «Критерии
  выборки» (чип по каждому присутствующему условию, включая `false`), дальше — общий с «По
  фильтрам» предпросмотр и кнопка «Составить список (N клиентов)»; удалены балл и обоснование
  в таблице, выбор «Показать 10/20/50», экспорт xlsx из этого режима и резолв id клиента по
  коду KCR (`fetchClientIdsByKcrCodes`) — поиск по кодам больше не нужен, закрепление
  отправляет сами критерии (те же поля фильтра). Закрывает п. 67 §10 целиком, подпункт о чипах
  `false` п. 63 §10 и (а) п. 52 §10. Рассмотренная и отклонённая альтернатива — пускать в БД
  сырой SQL, написанный моделью: правило AGENTS.md запрещает интерполировать данные запроса
  в SQL; в бэкенде нет нативных запросов и read-only роли БД (приложение работает единственным
  пользователем `kcr` с полными правами); показатели долга, доли непереданных и динамики не
  лежат колонками — считаются в Java по срезам (`DynamicsService.getClientDebtInfo`), поэтому
  SQL повторял бы эту логику вторым языком. Тесты: новый `WorklistFilterIntegrationTest`
  (4, PostgreSQL, предпросмотр «сырым» camelCase-JSON), `WorklistServiceTest` +5; полный прогон —
  `BUILD SUCCESSFUL`, 299 тестов, 0 ошибок.

- самостоятельная регистрация закрыта, учётные записи и массовое освобождение — на администраторе,
  в интерфейсе публичное имя вместо username (2026-12-06): `POST /api/v1/auth/register` удалён
  целиком (контроллер, сервисный сценарий, `RegisterRequest`; интеграционный тест проверяет 404;
  `login`/`refresh`/`logout` не менялись) — закрывает п. 45 §10. Новое `POST /api/v1/users`
  (админ, `@PreAuthorize hasRole('ADMIN')`): тело `{username` (3–50), `password` (8–100),
  `displayName` (1–100), `email` опционален, `role` `OPERATOR`/`ADMIN` — по умолчанию
  `OPERATOR}`, 201 → `UserResponse{id, username, displayName, role}`; занятый username/email →
  409 `USERNAME_ALREADY_TAKEN`/`EMAIL_ALREADY_TAKEN` (коды сохранены и переиспользуются);
  `GET /api/v1/users` отдаёт `displayName`. Публичное имя: миграция
  `V16__user_display_name.sql` (nullable-колонка → backfill из username → SET NOT NULL —
  литеральный NOT NULL ADD COLUMN на непустой базе не проходит), `User.displayName`,
  JWT-claim `display_name` при выдаче (без bump'а token-version: старые токены — клиентский
  fallback на `preferred_username`); user-facing DTO переименованы: `ClientResponse.assigneeUsername`
  → `assigneeDisplayName`, `CallListClientResponse.assigneeUsername` → `assigneeDisplayName` и
  `addedByUsername` → `addedByDisplayName`, `CallListSummaryResponse.updatedByUsername` →
  `updatedByDisplayName`, `EventResponse.authorUsername` → `authorDisplayName`,
  `ImportSessionResponse.createdBy/appliedBy/rejectedBy` → displayName-варианты; тексты событий
  на клиенте используют displayName («Ответственный: <имя> → освобождён»); вход остался по
  username. Массовое освобождение: `POST /api/v1/clients/release-by-user` (админ, тело
  `{userId}`), одна транзакция — сбор id по ответственному, bulk UPDATE
  `clients SET assignee_id = NULL` (этап не трогается) и по событию `ASSIGNEE_CHANGED` на
  освобождённого клиента с автором-администратором; ответ `{userId, releasedCount}`, ноль
  клиентов — 200 с 0, неизвестный пользователь — 404 `USER_NOT_FOUND`. Фронтенд: регистрация
  удалена (одна карточка входа с подсказкой «Регистрация закрыта — аккаунты выдаёт
  администратор»), шапка показывает displayName, колонки ответственного читают
  `assigneeDisplayName`; новая страница `/admin` (`Protected adminOnly`): таблица пользователей
  (username, displayName, роль, «в работе N», «Освободить (N)» с подтверждением) и форма
  создания учётной записи (валидация зеркалит бэкенд); новый `api/admin.js` (`createUser`,
  `releaseClientsByUser`, `countClientsInWork` через `GET /clients?assigneeId=&page=0&size=1`
  → `totalElements`). Тесты: +24 бэкенд-теста (создание/нормализация/контроллер пользователя,
  release-by-user — сервис, контроллер и интеграция, пересеянные интеграционные фикстуры,
  register-404); полный прогон на момент внедрения — 351 тест, 0 ошибок; vitest-харнес
  фронтенда (вне репозитория) — 19/19 в 4 новых файлах, визуальная проверка на стенде.
  Частичное закрытие п. 58 §10 (создание аккаунтов и освобождение; включение/выключение,
  смена роли/пароля и прочее — остаются).

- письма клиентам из карточки клиента: SMTP-отправка с бэкенда и ИИ-заполнение шаблонов
  (2026-12-06): ответственный оператор (для любого клиента — админ) нажимает «Составить письмо»,
  выбирает один из трёх шаблонов, ИИ вставляет значения в `{{плейсхолдеры}}` (менять текст письма
  нельзя), черновик проходит ревью в карточке и уходит реальным SMTP. Новый домен `emails/`
  (§3, §4): `GET /api/v1/email-templates` (обе роли — сырые шаблоны с `{{…}}`, метаданные ручных
  полей `extras` и префиллы `defaults` из `app.mail.defaults.*`), `POST
  /api/v1/clients/{id}/emails/drafts` (201 → `EmailDraftResponse`), `GET …/emails/drafts`
  (последние 20, новые раньше), `POST …/emails/drafts/{draftId}/send` — доступ на все операции
  «админ или ответственный клиента» (`EmailAccessPolicy` по образцу `StagePolicy`, иначе 403
  `EMAIL_ACCESS_FORBIDDEN`). Составление — одна транзакция: шаблон по `code`
  (`EMAIL_TEMPLATE_NOT_FOUND`), проверка получателя (`EMAIL_RECIPIENT_INVALID`) и обязательных
  extras (`EMAIL_EXTRA_REQUIRED`, сообщение называет поле), сборка facts (автоматические из
  карточки: `organizationName`, `kcrCode`, `contactFullName` — пустой → «коллега», `operatorName`
  из `displayName`; ручные extras; у CALL_MISSED `deadline` бэкенд считает сам — сегодня
  (Europe/Moscow) + 14 дней, «20 декабря 2026 г.»), вызов kcr-ml `POST /api/v1/ai/letters/fill`
  через `MlServiceClient` (недоступен — 503 `AI_SERVICE_UNAVAILABLE`), проверка целостности
  `LetterIntegrityValidator` — все литеральные сегменты шаблона обязаны остаться в тексте в
  исходном порядке (сравнение после нормализации пробелов) и `{{` не должно остаться, провал —
  502 `LETTER_FILL_INVALID`, черновик не сохраняется; сохранение `EmailDraft(PENDING)`. Отправка:
  статус `PENDING` обязателен (409 `EMAIL_DRAFT_ALREADY_SENT`), SMTP не настроен — 503
  `MAIL_NOT_CONFIGURED`, успех — `SENT` и `sentAt`. Миграция `V15__email_letters.sql`:
  `email_templates` (уникальный `code`; сид трёх шаблонов — тексты дословные, не редактируются) и
  `email_drafts` (`PENDING`/`SENT` под CHECK, FK на clients/users, индекс по клиенту). SMTP:
  `spring-boot-starter-mail`, секция `app.mail.*` в `application.yaml`/`application-prod.yaml`
  (env `MAIL_ENABLED`, `SMTP_HOST/PORT/USERNAME/PASSWORD`, `MAIL_FROM`, `DOXI_URL`,
  `DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`, `POST_ADDRESS`; бин `JavaMailSender` только при
  `app.mail.enabled=true`). kcr-ml — новая ручка `POST /api/v1/ai/letters/fill` (§7 его
  ARCHITECTURE.md): router-level `require_internal_token` без principal, запрос
  `{templateSubject, templateBody, facts}` → ответ `{subject, body}`, системный промпт —
  константа в `domain/letter_prompts.py` (вставка значений с подбором грамматической формы,
  ссылки/адреса/коды дословно, остальной текст не менять), невалидный ответ — один ретрай, затем
  502 `LLM_INVALID_RESPONSE`. Фронтенд: кнопка «Составить письмо» в слоте действий карточки
  (видна админу и ответственному), пошаговая модалка `EmailComposeModal` (радио-карты шаблонов с
  подставленными для показа `{{organizationName}}`/`{{kcrCode}}`, получатель, extras с префиллом),
  блок ревью `LetterDraftBlock` («Подтвердить и отправить», «Перегенерировать» — новый черновик с
  тем же шаблоном и extras), переиспользуемая `components/ui/Modal`. Тесты: новые
  `EmailServiceTest`, `EmailControllerTest`, `LetterIntegrityValidatorTest` (бэкенд); ml —
  `tests/unit/test_letter_service.py` и `tests/integration/test_letter_fill_api.py`
  (happy/ретрай/401/502); фронтенд — vitest-файлы вне репозитория (кнопка по ролям, смена набора
  полей по шаблону, создание черновика и перезагрузка, рендер блока и отправка).

- read-only бэкенд-методы для кросс-клиентских вопросов ИИ-помощника (2026-12-06):
  `GET /api/v1/clients/taken-in-work?from&to&limit` — клиенты, взятые в работу в диапазоне дат
  (лимит по умолчанию 200, максимум 500); факт «взяли в работу» отдельным полем не хранится и
  восстанавливается по событиям — `client_events` типа `ASSIGNEE_CHANGED` от действия
  «Взять в работу» (у событий нет структурного payload со старым значением — факт «взяли в
  работу» определяется текстовым префиксом «Взят в работу: » (LIKE), константа
  `TAKE_COMMENT_PREFIX` в `ClientService` — общая для писца и читателя; переназначение и
  освобождение пишут другие тексты); в ответе — `clientId`, `kcrCode`, `clientName`, `inn`, `takenAt`, `takenBy`
  (displayName автора), текущие `stage`/`assigneeName`/`inWork`, `currentUntransferredPercent`
  (считается на чтении из последнего среза, та же логика и округление, что у карточки клиента;
  null при total ≤ 0) и `openClaimsCount`; кросс-клиентский `GET /api/v1/claims?status&limit` —
  претензии с `kcrCode`/`clientName`, `status` — необязательная comma-выборка из `NEW`, `SENT`,
  `RECEIVED`, `SATISFIED`, `CANCELLED` («незакрытая претензия» = `NEW`/`SENT`/`RECEIVED`), лимит —
  те же 200/500; необязательный Boolean `hadUntransferredDocuments` в `WorklistFilterRequest`
  (`POST /worklist/preview`, `/generate`) — «у клиента существовал срез с
  not_transferred_documents > 0»: вместе с существующим `minUntransferredPercent` отвечает на
  вопрос «были неотправленные документы и сейчас >10%». Все три добавления read-only,
  `@PreAuthorize` как у соседних эндпоинтов, без миграций.
- четыре новых инструмента чата kcr-ml (2026-12-06, tool-calling): `build_client_brief` —
  краткая история клиента перед звонком, переиспользует детерминированный сборщик фактов сводки
  (UC-2); `find_taken_in_work(from, to)`, `find_open_claims(statuses)` и
  `find_untransferred_documents(min_percent)` — поверх трёх новых методов `DataSourcePort`/
  `BackendApiDataSource`, то есть новых GET-эндпоинтов бэкенда из предыдущей записи. kcr-ml
  по-прежнему ходит в бэкенд только GET-запросами с токеном пользователя; детали инструментов —
  ARCHITECTURE.md kcr-ml.
- единый обзорный эндпоинт справочника для ml-аналитики (2026-12-06):
  `GET /api/v1/clients/overview` — одна выборка вместо постраничного fan-out
  `GET /clients` (≤100/страница, кап 500 клиентов на стороне ml) + `GET /snapshots`
  (≤500 id/запрос), которым ml вычитывал весь справочник порциями; ответ
  `ClientsOverviewResponse{clients, snapshots}` переиспользует `ClientResponse` и
  `SnapshotResponse` ( clientId уже в составе среза) в плоских массивах без группировки;
  область видимости — как у `GET /clients` (оператор — только свои клиенты по ответственному,
  админ — все); в `ClientAnalyticsService` два запроса: клиенты по scope (Specification с
  fetch join ответственного) и срезы по `client_id IN (…)` партиями по 1000 id;
  read-only, без миграций.
- аналитика и экспорт отчётов kcr-ml переведены на обзорный эндпоинт, кап 500 клиентов снят
  (2026-12-07): ml грузит справочник и срезы одним запросом `GET /api/v1/clients/overview`
  (§11.4) — постраничный скан на стороне ml удалён (`ai_max_scan_clients=500`, `scan_clients`,
  `iter_all_clients` больше не существуют), поля `scanned`/`truncated` в ответах аналитики
  вместе с капом не нужны; область видимости `/clients/overview` выровнена с
  `GET /api/v1/clients` — оба эндпоинта отдают весь справочник любому аутентифицированному
  пользователю, без фильтрации по роли на обеих сторонах. Пункт 41 §10 закрыт.
  2026-12-08: `/clients/overview` удалён — аналитика и экспорт переведены на нативные
  эндпоинты бэкенда (запись ниже).

- подсветка проблемного поля гаснет с корректным значением (2026-12-07): в форме правки строки
  класс `field-problem` и подсказка «Значение из файла: «…»» показываются, только пока текущее
  значение не проходит ту же проверку, что и при сохранении; исправленное поле возвращается к
  обычному виду (пустое обязательное поле остаётся подсвеченным).

- письма клиентам: адресат, период и ссылки/адреса — без ручного ввода (2026-12-07):
  `contactFullName` теперь «Имя Отчество» менеджера клиента, разбирается из свободного поля
  `clients.manager` («Фамилия Имя Отчество»: 3 слова и больше → 2-е и 3-е; 2 слова → оба, если
  второе похоже на отчество, иначе только второе; 1 слово → как есть; пустой `manager` → тот же
  разбор `contactPerson`, оба пусты → «коллега»); `period` — `reporting_period` последнего среза
  клиента (`document_transfer_snapshots`, последний по `snapshot_date`, затем по `id`) для всех
  шаблонов, оператор период больше не вводит (срезов нет — `EMAIL_EXTRA_REQUIRED` «Отчётный
  период не найден: у клиента нет ни одного среза»); `doxiUrl`/`instructionUrl`/`courierAddress`/
  `postAddress` бэкенд не отправляет — kcr-ml берёт их из своего окружения (`DOXI_URL`,
  `DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`, `POST_ADDRESS`; в compose перенесены из `app` в
  `ml`): перед вызовом LLM каждый плейсхолдер шаблона обязан получить непустое значение (пустая
  env-переменная — HTTP 500 с именем переменной, другой отсутствующий факт — 422), а ответ LLM
  обязан дословно содержать использованные env-значения (иначе ретрай, затем 502). Из бэкенда
  удалены `app.mail.defaults.*`, бин `MailDefaults` и блок `defaults` из
  `GET /api/v1/email-templates` (только `templates`); метаданные extras: CALL_MISSED и
  MEETING_AGENDA — без ручных полей, CALL_SUMMARY — `deadline` («Срок передачи документов»);
  автоматический +14 дней CALL_MISSED не изменился. Фронтенд: в модалке составления остались
  карты шаблонов, получатель и для CALL_SUMMARY «Срок передачи документов»; после перезагрузки
  страницы перегенерация восстанавливает только шаблон и получателя — ручной `deadline` вводится
  заново.

- типы клиента множеством и «Дата начала работы» (2026-12-08): у клиента теперь несколько типов
  одновременно — миграция `V17` завела таблицу `client_client_types` (любая комбинация
  `VIP`/`TECH_PARTNER`/`WORKS_VIA_MP`/`NEWCOMER`), одиночная колонка `clients.client_type`
  удалена, её значения перенесены. Новое поле карточки «Дата начала работы»
  (`clients.work_start_date`, DATE, nullable): колонка Excel-импорта парсилась и раньше
  (2026-12-03), но до клиента не доходила — теперь сохраняется; правит её в карточке только
  админ (оператору — только просмотр; попытка изменить — 403), стереть дату через API нельзя
  (отсутствие поля в запросе = «не менять»). Колонка «Тип клиента» в импорте принимает
  несколько значений через запятую/точку с запятой, неизвестное значение даёт issue на строке.
  NEWCOMER («Новичок») — ручной тип и одновременно авто-признак: клиент с датой начала работы
  менее 6 месяцев назад считается новичком и без ручного NEWCOMER (ровно 6 месяцев — уже не
  новичок); авто-новичок в БД не хранится — вычисляется на чтении и в наборе типов отображается
  один раз. Порог правила «новичок» прежний, база изменилась: категория динамики
  `NEWCOMER_RISK` («Долг у новичка») считается от `work_start_date`, а при её отсутствии —
  по-прежнему от `created_at` (появление в сервисе). `ClientResponse` отдаёт `clientTypes`
  (набор), `workStartDate` и вычисляемый `isNewcomer`; фильтр реестра по типам действует по
  эффективному набору клиента (ручные типы ∪ авто-новичок). Ограничения — п. 68 §10.

- аналитика и xlsx-экспорт переведены с kcr-ml на нативную реализацию бэкенда (2026-12-08):
  новый домен `analytics/` (§3, §11.4) — `GET /api/v1/analytics/{summary,dynamics,top-debt,operators}`
  (обе роли) и `POST /api/v1/analytics/export/xlsx` (только ADMIN; тело `{kind, title?, table?}`,
  ответ — xlsx-байты); агрегации считает Java (`AnalyticsService`): категория клиента — категория
  последнего среза (`DynamicsService`), группировка динамики по строке `reportingPeriod`,
  percent-фолбэк как в `SnapshotResponse`, «сегодня» — `BusinessDateService.today()`; xlsx пишет
  Apache POI (`XlsxWriter`, листы «Категории динамики», «Этапы работы», «Итоги», «Динамика по
  периодам», «Топ по доле непереданных», «Нагрузка операторов», passthrough таблиц; нейтрализация
  формульной инъекции). Из ai/-прокси удалены 5 маршрутов (4 analytics GET + `POST /export/xlsx`) —
  ml остался только для чата/brief/prioritize/писем; `GET /api/v1/clients/overview` удалён вместе
  с `ClientAnalyticsController`/`ClientAnalyticsService` — потерял всех потребителей. Фикс бага:
  ml отдавал ключи серий «Динамики по периодам» строчными (`no_debt…`), а фронт читал ВЕРХНИМ
  (`NO_DEBT…`) — все ячейки были 0; теперь ключи серий — имена enum `DynamicsCategory`
  (UPPERCASE), фронт не менялся. Контракт camelCase, `generatedAt`/`scanned`/`truncated` больше
  не отдаются (фронт их не читал), в `operators` добавлен `operatorId`; в ml удалены
  `analytics_service`/`export_service`/excel-подсистема (pandas/openpyxl) и
  `load_clients_overview` с кэшем, ~136→~105 тестов.

- сессии диалога ИИ-помощника и «Новый чат» (2026-12-08): чат kcr-ml отвязан от WS-соединения —
  сессии живут в реестре `ml/src/kcr_ml/application/session_registry.py` по ключу
  (user_id, conversation_id) (user_id — из identity-заголовков handshake; реестр создаётся
  в `app.state` ml); ленивое выселение по TTL `ai_chat_session_ttl_minutes=120`, потолок
  `ai_chat_max_sessions=200` с вытеснением наименее активных, per-session `asyncio.Lock`
  сериализует ходы. Кадр `user_message` получил опциональное `conversation_id` (1–64 символа,
  `[A-Za-z0-9_-]`, UUID с фронтенда) — невалидный даёт кадр ошибки `VALIDATION_FAILED` и close
  1008, без поля — прежнее поведение (сессия в соединении); бэкендовый релей (домен `ai/`)
  не менялся — пересылает кадры как есть. История диалога хранится целыми ходами, теперь
  с tool-сообщениями — модель помнит выдачи инструментов между ходами (содержимое
  tool-сообщений в истории обрезается до `ai_chat_tool_history_chars=3000` с маркером
  «…[обрезано]»), лимит `ai_chat_history_limit=20` сообщений режется только целыми ходами.
  Фронтенд: новый `client/kcr-frontend/src/pages/AiChatPage/chatStore.js` — история сообщений
  (только id/role/text/table, до 40 записей) и `conversation_id` в localStorage под ключами
  `kcr.aiChat.history:<userId>` / `kcr.aiChat.conversation:<userId>`: hydrate при монтировании,
  persist по завершении хода; «Переподключиться» больше не очищает чат; добавлена кнопка
  «Новый чат» (новый `conversation_id` + очистка). Осознанные ограничения: перезапуск ml теряет
  активные диалоги (durable-хранилища нет — компромисс, вариант с БД отложен); история
  в localStorage переживает перезагрузку браузера и изолирована по пользователю; диалог
  продолжается, пока сессия не вытеснена по TTL/потолку. Детали — §5.

- имперсонация вызовов ml к бэкенду (2026-12-08): tool-вызовы ml шли под JWT пользователя,
  замороженным при открытии WS-соединения, — access-токен живёт 15 минут, и долгие диалоги
  падали с 401 при вызове tool-эндпоинтов. Договорено не продлевать токен, а имперсонировать
  (выбор пользователя — снять 15-минутное ограничение долгих диалогов): новый
  `security/InternalTokenImpersonationFilter` перед `BearerTokenAuthenticationFilter`
  принимает пару заголовков `X-Internal-Token` + `X-Kcr-User-Id` (тот же якорь доверия
  ml↔backend, что на исходящих вызовах бэкенда к ml и на WS-handshake — `app.ml.internal-token`),
  сверяет токен constant-time и аутентифицирует запрос как пользователя из БД (роль из БД,
  заголовок роли не доверяем) с тем же principal `CustomUserDetails`, что у JWT-цепочки;
  неверный токен/неизвестный или нечисловой id — 401; без заголовков фильтр прозрачен, JWT-логин
  и WS-хендшейк (ticket→JWT) не менялись. Интеграционный тест
  `InternalTokenImpersonationIntegrationTest` — все кейсы контракта (успешная имперсонация с
  проверкой user-scoped данных, 401 на неверный токен/неизвестный/нечисловой id, прозрачность
  при одиночном заголовке, целность JWT-доступа, роль из БД).

- perf/импорт (2026-12-14): закрыты пп. 49, 50 и 64 §10. N+1 и тяжёлые выборки: `GET /clients` и
  `GET /worklist/today` — двухшаговая выборка (страница id → батчевый `findAllByIdWithAssignee`,
  порядок страницы сохранён), лента событий — `findByClientIdWithAuthor` (`JOIN FETCH e.author`,
  явный `countQuery`), ответственные в превью/генерации — тот же батчевый запрос; долговые
  фильтры списка на обзвон перенесены в БД (`clients/DebtFilters`: коррелированный `EXISTS` с
  вложенным NOT-EXISTS по последнему срезу — порядок `snapshotDate`, `id`; сохранённой
  `dynamics_category` доверяем, §4; строки с NULL-категорией исключаются категорийными фильтрами
  вместо пересчёта в памяти — осознанное следствие), снапшоты для ответа грузятся партиями по
  1000 id и только для результата; `GET /worklist/call-list` пагинирован (page/size, дефолт 0/20,
  максимум `PageLimits.MAX_PAGE_SIZE` = 100, в ответе плоские `page`/`size`/`totalElements`/
  `totalPages` рядом с прежними полями, плюс серверный `inWorkCount` — «в работе» по всему
  списку одним COUNT, чтобы сводка не зависела от страницы; `POST /generate` — те же плоские
  поля через общий record;
  preview и DELETE без изменений). Шум IMPORT-событий: обновление клиента — событие только при
  фактическом изменении полей, в комментарии перечень изменённых полей русскими подписями из
  алиасов парсера («обновлён (изменены: ИНН, наименование, …)»); импорт срезов — одно событие
  `IMPORT` на клиента за импорт с сегментами «период «…», срез …: не передано X → Y» (первый
  срез — без стрелки), неизменившиеся счётчики сегмент не дают, нет изменений — нет события;
  хранение срезов и расчёт динамики не тронуты. Лента: `GET /api/v1/clients/{id}/events` принял
  необязательный `?type=` (значения enum), фронт добавил фильтр «Тип событий» («Все события»
  по умолчанию). Фронтенд: пагинация закреплённого списка на общем `Pagination`, сортировка
  колонок в серверном режиме действует в пределах страницы. Импорт Excel: .xlsx читается
  потоково (SAX по `XSSFReader`, `XlsxSheetReader` + лёгкая модель строк
  `SheetCell`/`SheetRow`/`SheetModel`), usermodel-адаптер сохранён для .xls и как эталон (магия
  «PK» → SAX, иначе usermodel), `ExcelCells` переписан на модель строк, алгоритмы шапки/колонок
  не менялись; паритет парсера: 15/15 SHA-256 дайджестов `ParseResult` совпали с базлайном
  старого кода (реальные выгрузки + синтетика репо + 6 генератов, включая ошибочные контракты)
  и живой дифференциальный прогон usermodel vs SAX на 67 файлах — `ParseResult` байт-в-байт
  равны (1 474 173 ячейки / 92 482 строки: тип, значение, эффективный формат, date-флаг), ноль
  расхождений; куча на реальном файле 2,9 МБ — 404 МБ → 121 МБ занятой после парса (≈3,3 раза
  меньше). Три benign-отклонения SAX (parser-invisible): пустой `inlineStr` даёт null вместо
  «»; namespace-слепый матч «row» ловит `xdr:row`-анкеры OLE-объектов как фантомные пустые
  строки (на парсинг не влияют); на заведомо битых файлах класс исключения может отличаться —
  оба семейства ловятся в `ClientUpsertService`/`SnapshotImportService` → тот же 400
  `IMPORT_FILE_UNREADABLE`. Лимит multipart 10 МБ (§7) без изменений, явный -Xmx не потребовался.
  Проверки: BE — 462/0 `gradle build` с живой PostgreSQL; FE — vitest 194/0.

Выявленные проблемы и требуемые изменения собраны в §10 (архитектурные ревью 2026-10-24,
2026-10-29 и 2026-11-28); ранее перечислявшиеся здесь «известные особенности» включены туда.

---

## 10. Требуемые изменения (архитектурные ревью)

Раздел фиксирует проблемы, выявленные ревью от 2026-10-24 (пп. 14–26), повторным ревью
2026-10-29 по фактическому коду после закрытия пп. 1–13 и 17 (пп. 27–37) и полным ревью
монорепо 2026-11-28 (пп. 38–63 — по всем трём сервисам), и целевые решения.
Пункты пронумерованы сквозной нумерацией, порядок внутри группы — порядок внедрения. Закрывая пункт,
обнови затронутые разделы (§1–§9) в том же изменении и удали закрытый пункт отсюда;
нумерация оставшихся пунктов не сдвигается — номера используются как ссылки из других разделов.
Факты в пунктах 38–63 подтверждены запуском (тесты, живые запросы к API), а не только чтением кода.

### P1 — блокирует (ревью 2026-11-28)

40. **«Новичок» считается от `clients.created_at`.**
    (а) `created_at` — момент появления строки в этой БД: после первого импорта все клиенты
    считаются новичками 6 месяцев → каждый должник получает `NEWCOMER_RISK`, остальные категории
    маскируются, а порог 5% обходится для всех — список на обзвон заполняется всеми должниками
    (итог при этом известен: колонка «документов всего» выгрузки импортируется — п. 39 §10 снят).
    С включённым по умолчанию в интерфейсе фильтром «низкой динамики» (`lowDynamics`) предпросмотр
    на свежей базе наоборот пуст: `NEWCOMER_RISK` под него не попадает (проверено живьём
    2026-11-28 на только что созданном клиенте с импортированным срезом 96/25 — доля 26,04,
    категория `NEWCOMER_RISK`: без `lowDynamics` клиент проходит, с ним — пусто).
    (б) ~~`DynamicsService.monthsBetween` обрезает отрицательное значение нулём → срез с датой раньше
    `created_at` (импорт истории) всегда `NEWCOMER_RISK`. В dev-БД это видно напрямую: из 5945
    сохранённых срезов есть только `NO_DEBT` (3737) и `NEWCOMER_RISK` (2208), ни одного среза с
    другой категорией долга — даты срезов (январь–май 2026) раньше момента исходной загрузки
    клиентов.~~ Целевое решение: брать дату подключения
    из данных (дата первого КЦР/договора из выгрузки — вопрос 2 §11.7) либо заполнять `created_at`
    исторической датой при загрузке; ~~возвращать `false`, если дата среза раньше даты появления;
    то же в `ml/src/kcr_ml/domain/dynamics.py`.~~ закрыто 2026-12-03: `isNewcomer` возвращает `false`,
    если дата среза раньше `created_at`, `monthsBetween` больше не обрезает отрицательные месяцы
    (§4); Python-классификатор kcr-ml удалён — категория берётся из `SnapshotResponse` бэкенда
    (§11.4). Вопрос п. (а) о смысле `created_at` (вопрос 2 §11.7) остаётся открытым.

41. **~~kcr-ml обрабатывает только первые 500 клиентов и ходит в бэкенд построчно~~** — закрыто
    2026-12-07, кап снят (ниже — история пункта и запись о закрытии).
    ~~`AI_MAX_SCAN_CLIENTS=500` (умолчание) обрезает справочник (`iter_all_clients`),
    `load_clients_with_snapshots` и `prioritize` делают по GET `/clients/{id}/snapshots` на клиента,
    последовательно. При ~5,9 тыс. клиентов аналитика (`summary`, `dynamics`, `top-debt`) и
    приоритизация считаются по ≤ 500 клиентам (первые по id), признака усечения в ответе нет —
    показанные как факт числа неверны; страница аналитики запускает три таких прохода
    (≈1500 последовательных запросов). Целевое решение: bulk/агрегатные эндпоинты бэкенда
    (`GET /api/v1/snapshots?…` по набору клиентов и периоду, `GET /api/v1/stats/summary` — остаток
    шага 4 §11.8), поля `truncated`/`scanned` в ответах, ограниченный параллелизм, общий httpx-клиент.
    Частично закрыто 2026-12-03 (§11.4): в бэкенде bulk-эндпоинт
    `GET /api/v1/snapshots?clientIds=…&from=…&to=…` (аутентифицирован; до 500 id за запрос;
    ISO-даты включительно; ответ — массив `{clientId, snapshots[]}` по клиентам, у которых
    срезы есть, упорядочено по clientId и дате среза; элементы срезов — как в
    `GET /clients/{id}/snapshots`). kcr-ml грузит срезы через него пачками по 200 id с
    ограниченным параллелизмом (настройка `BACKEND_CONCURRENCY`, по умолчанию 4) и одним общим
    httpx-клиентом на всё время жизни приложения; ответы аналитики (`summary`, `dynamics`,
    `top-debt`, `operators`) и `prioritize` несут `scanned` (число обработанных клиентов) и
    `truncated` (справочник обрезан по `AI_MAX_SCAN_CLIENTS`). Осталось: агрегатный
    `GET /api/v1/stats/summary` (шаг 4 §11.8) и показ усечения на фронте; лимит 500 остался
    (теперь явный — `truncated`). 2026-12-06 (§9): приоритизация выбыла из пункта — kcr-ml
    больше не сканирует клиентов (только извлекает критерии отбора) и `scanned`/`truncated`
    в ответе не несёт; лимит 500 касается аналитики и экспорта отчётов.~~
    Закрыто 2026-12-07 (§9, §11.4): кап снят целиком — аналитика и экспорт отчётов kcr-ml
    получают справочник и срезы одним `GET /api/v1/clients/overview` (весь справочник любому
    аутентифицированному пользователю — область видимости та же, что у `GET /api/v1/clients`,
    без фильтрации по роли на обеих сторонах; `ClientsOverviewResponse{clients, snapshots}`);
    постраничный скан на стороне ml (`ai_max_scan_clients=500`, `scan_clients`,
    `iter_all_clients`) удалён, поля `scanned`/`truncated` вместе с капом не нужны;
    `GET /api/v1/stats/summary` ml больше не требует — агрегаты по категориям динамики он
    считает из полного справочника сам (для бэкенда и фронтенда `GET /stats/summary` остаётся
    остатком шага 4 §11.8). (2026-12-08: `/clients/overview` удалён, аналитика и экспорт —
    нативные эндпоинты бэкенда `/api/v1/analytics` — §9, §11.4.)

44. **Права оператора в операторском цикле.**
    Проверено живьём: (а) ~~`POST /clients/{id}/events` не проверяет владельца — оператор фиксирует
    звонки/комментарии и меняет `next_contact_at` на чужом клиенте (смена этапа ограничена
    `StagePolicy`, события — нет)~~; (б) ~~`POST /clients/{id}/take` не смотрит на этап — берётся любой
    свободный клиент, включая `NOT_IN_WORK`, то есть отбор администратора обходится~~; (в) ~~взятие не
    меняет этап — клиент с ответственным остаётся `IN_POOL`/`NOT_IN_WORK`, фильтры по этапу вводят
    в заблуждение, kcr-ml считает его «не в работе» (п. 55)~~. Нужно решение и правки: ~~события — только
    своему клиенту (админ — любому); `take` — только `IN_POOL` без ответственного (либо явный
    признак «можно брать вне пула»); при взятии `IN_POOL → FIRST_CALL` автоматом~~; определить, что
    происходит с ответственным при возврате администратором в `NOT_IN_WORK`/`COMPLETED`
    (сейчас остаётся, взять клиента другому нельзя). Частично закрыто 2026-12-03 (§9, §11.4):
    (а) OPERATOR создаёт события только клиентам, где он ответственный, ADMIN — любым, иначе
    403 `ACCESS_DENIED` (системные события через `record` не затронуты); (б) `take` разрешён
    любому клиенту без ответственного на любом этапе — один условный UPDATE
    (`WHERE assignee_id IS NULL`, этап в условии не участвует; гейт по `IN_POOL` снят вместе
    с отдельным кодом отказа); отказы: `CLIENT_ALREADY_TAKEN`, `CLIENT_NOT_FOUND`; (в) при
    взятии из `NOT_IN_WORK`/`IN_POOL` этап становится `FIRST_CALL`, рабочий этап сохраняется;
    в историю пишется «Взят в работу: …», а «Этап: … → FIRST_CALL» — только при фактической
    смене этапа.
    Открытым остаётся только вопрос об ответственном при возврате клиента администратором.

### P2 — надёжность, безопасность, производительность (ревью 2026-11-28)

46. **Антибрутфорс за прокси и блокировка как DoS.** (а) nginx стенда не ставит `X-Forwarded-For`/
    `X-Real-IP` — бэкенд для всех видит адрес прокси; (б) `AuthController.clientIp` безусловно верит
    первому значению XFF, а nginx передаёт заголовки клиента как есть — подмена
    `X-Forwarded-For` даёт злоумышленнику новый бакет на каждый запрос, лимит за стендом
    обходится; (в) блокировка
    считается только по username: пять неверных паролей блокируют любой известный аккаунт
    (включая `admin`) на 15 минут, повторно без ограничений. Целевое решение: в nginx
    `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for` и `X-Real-IP $remote_addr`;
    доверие XFF — явным флагом, по умолчанию выключено (дополняет п. 35); блокировка по паре
    username+IP либо с нарастающей задержкой; security-события в лог (п. 19).

47. **Нет rate limiting / квот на LLM-эндпоинты.** LLM-эндпоинты (`prioritize`, `brief`, чат)
    без rate limiting и квот — любой аутентифицированный пользователь генерирует затраты у
    провайдера. Целевое решение: лимиты на пользователя. Частично закрыто 2026-11-28 (домен
    `ai/`, §5): токен в query WebSocket заменён одноразовым ticket
    (`POST /api/v1/ai/chat/ticket`, handshake принимает только его) — access-токен больше не
    попадает в access-логи nginx и uvicorn; соединение больше не принимается до проверки —
    чужой ticket отклоняется 401 до upgrade, недоступный kcr-ml — отказ handshake 503.
    Дополнение 2026-12-08: сессии диалога kcr-ml отвязаны от соединения (реестр по
    (user_id, conversation_id), §5) — переподключение WS продолжает тот же контекст, а не
    начинает диалог заново; квот и rate limiting это по-прежнему не добавляет.

48. **`recordUrl` без валидации схемы — stored XSS.** ~~В `EventCreateRequest.recordUrl` только
    `@Size`; значение `javascript:alert(1)` сохраняется (проверено) и рендерится в `HistoryFeed`
    как `<a href=…>` — клик по «прослушать» исполняет скрипт в origin приложения (React 18 лишь
    пишет предупреждение). Целевое решение: разрешать только `http(s)://` в DTO (`@Pattern` или
    своя constraint) и~~ в `safeUrl`-хелпере на фронте. Частично закрыто 2026-12-03 (§4, §6):
    `recordUrl` в DTO проверяется `@Pattern` `(?i)^https?://\S+$` — иначе 400 `VALIDATION_FAILED`;
    пустое значение нормализуется в null. Осталось: `safeUrl`-хелпер на фронте.

49. **N+1 и тяжёлые выборки.** (а) ~~`GET /clients` — `ClientResponse.from` читает
    `assignee.username` по строке (до 100 лишних SELECT на страницу);~~ закрыт 2026-12-14:
    двухшаговая выборка в `GET /clients` и `GET /worklist/today` — страница id, затем батчевый
    `findAllByIdWithAssignee`, порядок страницы сохранён; (б) ~~история клиента —
    `author.username` по событию;~~ закрыт 2026-12-14: лента читается `findByClientIdWithAuthor`
    (`JOIN FETCH e.author`, явный `countQuery`); (в) ~~предпросмотр/генерация списка на обзвон —
    ответственный по каждому клиенту;~~ закрыт 2026-12-14: ответственные превью/генерации —
    батчево `findAllByIdWithAssignee`; (г) ~~`SnapshotImportService.preview` — SELECT на строку (`resolveTotal`), тогда
    как `apply` уже батчевый;~~ закрыт 2026-11-28: итог для строк без колонки «документов всего»
    наследуется одной батчевой выборкой истории — общим с `apply` `loadHistory`, и только для тех
    клиентов, у которых итога в файле нет (§9); (д) ~~предпросмотр/генерация грузят всех клиентов и все
    их срезы в память и передают тысячи id в `IN (…)`;~~ закрыт 2026-12-14: долговые фильтры
    перенесены в БД — новый `clients/DebtFilters`: коррелированный `EXISTS` по срезам клиента с
    вложенным NOT-EXISTS «нет более нового среза» (порядок `snapshotDate`, `id`); сохранённые
    `dynamics_category` доверяются (§4); семантика stored-NULL `dynamics_category`: строки с
    NULL-категорией исключаются категорийными фильтрами вместо пересчёта в памяти — осознанное
    следствие «доверяем сохранённому»; снапшоты для ответа грузятся партиями по 1000 id и только
    для результата; (е) ~~`GET /worklist/call-list` без пагинации.~~ закрыт 2026-12-14: эндпоинт
    пагинирован (`page`/`size`, дефолт 0/20, максимум `PageLimits.MAX_PAGE_SIZE` = 100), ответ
    несёт плоские `page`/`size`/`totalElements`/`totalPages` рядом с прежними
    `totalClients`/`updatedAt`/`updatedByDisplayName`, плюс серверный `inWorkCount` — «в работе»
    по всему списку одним COUNT, чтобы сводка не зависела от страницы; `POST /worklist/generate`
    возвращает те же
    плоские поля через общий record (`CallListSummaryResponse`); `POST /preview` и
    `DELETE /worklist/call-list` без изменений. Фронтенд: пагинация закреплённого списка на
    общем `Pagination`, сортировка колонок в серверном режиме действует в пределах страницы.

50. **Шум IMPORT-событий в истории клиента.** ~~`ClientUpsertService.apply` пишет «Импорт клиентов:
    обновлён» каждой строке файла при каждом импорте, даже если ни одно поле не изменилось (тысячи
    событий на загрузку — по одному на клиента); `SnapshotImportService.apply` — по событию на
    каждый срез (при еженедельных загрузках лента зарастает, реальные звонки уходят на дальние
    страницы; в комментарии только «не передано N»). Целевое решение: событие только при фактическом
    изменении полей и с их перечнем в комментарии; для срезов — одно событие на клиента на импорт
    с дельтой («не передано 12 → 9»); в ленте — группировка/фильтр по типу.~~
    Закрыт 2026-12-14 (§9): `ClientUpsertService` пишет событие обновления только при фактическом
    изменении полей, в комментарии — перечень изменённых полей русскими подписями из алиасов
    парсера («Импорт клиентов (загрузка №N): обновлён (изменены: ИНН, наименование, …)»);
    `SnapshotImportService` — одно событие `IMPORT` на клиента за импорт с сегментами «период
    «…», срез …: не передано X → Y» (первый срез — без стрелки: «не передано X»); неизменившиеся
    счётчики сегмент не дают, нет изменений — нет события; хранение срезов и расчёт динамики
    не тронуты. Лента: `GET /api/v1/clients/{id}/events` принял необязательный `?type=` (значения
    enum `ClientEventType`), фронт добавил фильтр «Тип событий» («Все события» по умолчанию).

51. **Импорт: идемпотентность и канонический период.** (а) ~~Нет защиты от повторного применения
    того же файла за тот же период и дату — каждый apply создаёт новые строки срезов и события
    (двойная отправка дублирует тысячи строк и искажает динамику);~~ закрыто 2026-12-03 (§9):
    применение идёт по id сессии загрузки — блокировка строки и проверка статуса, повторное
    подтверждение отклоняется 409 `IMPORT_SESSION_ALREADY_APPLIED`; повторная загрузка того же
    файла не блокируется (осталось): на стадии 2 в предпросмотре появится только предупреждение
    со ссылкой на прошлую загрузку (`duplicate_session_id`); (б) `reporting_period`
    хранится как введённый администратором текст (с 2026-12-03 лист в файле один и берётся независимо
    от имени, но период по-прежнему свободный текст) — один файл, загруженный как «1 кв 2026» и
    «1 квартал 2026», даёт два разных периода, наследование итога и фильтры ломаются; (в)
    ~~исключения парсера гасятся в `IMPORT_FILE_UNREADABLE` без лога
    причины;~~ закрыто 2026-11-28: причина логируется — WARN с классом и сообщением исключения одной
    строкой, полный стек — DEBUG (§9); (г) скачиваемый файл проблемных строк из ТЗ не сделан (только
    JSON). Целевое решение: отклонять либо заменять по `(клиент, период, дата)` (решение); по (б)
    вариант «хранить имя листа как период» отклонён пользователем 2026-12-03 (период — поле, которое
    вводит администратор), целевое решение не выбрано; выгрузка проблемных строк в xlsx.

52. **Список на обзвон: фильтры, расхождение предпросмотра и фиксации, аудит.**
    (а) ~~у `WorklistFilterRequest` нет критериев по этапу/ответственному/«не в работе» — администратор
    не может исключить клиентов, уже взятых в работу (сценарий ТЗ «не в работе»), они попадают в
    общий список~~ — закрыто 2026-12-06 (§9): поля `inWork` (`true` — есть ответственный или этап
    не `NOT_IN_WORK`/`IN_POOL`; `false` — точное отрицание) и `assigned` (ответственный задан /
    не задан) дают фильтр «не в работе» и по наличию ответственного;
    (б) ~~`CallListPage.handleGenerate` отправляет *текущее* состояние фильтров, а кнопка
    показывает число из предпросмотра — закреплённый список может отличаться от просмотренного
    (поле `clientIds` в запросе есть именно для фиксации)~~ — закрыто 2026-12-05 (§9):
    закрепление отправляет ровно тот запрос, по которому сделан предпросмотр;
    (в) `generate` с фильтрами без совпадений
    всё равно очищает существующий список (`deleteAllFast` до проверки пустоты), подтверждения при
    замене нет; (г) без долговых фильтров в список попадают клиенты без долга и переводятся
    в `IN_POOL`; (д) составление/очистка списка не оставляют следа (кто, когда, сколько);
    (е) системный комментарий «Included in call list (common pool)» — единственный на английском;
    (ж) если доля неизвестна (в файле срезов нет колонки итога и наследовать нечего), фильтр порога
    молча отбрасывает клиента, кроме новичков, — интерфейс должен предупреждать «доля неизвестна
    у N клиентов» (остаток снятого пункта 39).
    Целевое решение: фильтры этапа/ответственного; фиксация по `clientIds` из предпросмотра;
    подтверждение и сохранение списка при пустой выборке; требование долга > 0 на сервере;
    событие/лог на составление и очистку; русские комментарии; явное предупреждение о неизвестной доле.

53. **Ручные правки карточки не попадают в историю; системные комментарии.**
    (а) `PATCH /clients/{id}` и `POST /clients` не пишут событие — правки контактов, менеджера,
    типа не прослеживаются, хотя ТЗ требует единую историю каждого действия; (б) обновление при
    импорте молча перезаписывает вручную исправленные поля; (в) системные комментарии содержат имена
    enum («Этап: NOT_IN_WORK → IN_POOL», «статус NEW → SENT») вместо русских подписей;
    (г) очистить необязательное поле через PATCH нельзя (null = «не менять»), вернуть «нет данных»
    для триады тоже. Целевое решение: событие на ручную правку (с перечнем изменённых полей) и на
    перезапись вручную изменённых значений при импорте (либо защита таких полей); структурированные
    поля события (`fromStage`/`toStage`) с подписью на клиенте; явная семантика очистки (JSON Merge
    Patch либо признак `clear`).

54. **Часовой пояс «сегодня».** ~~`ClientService.findDueToday` берёт `LocalDate.now()` в зоне
    сервера, kcr-ml — `date.today()`~~, контейнеры работают в UTC, фронт показывает дату браузера:
    с 00:00 до 03:00 МСК списки «сегодня» расходились на сутки. Целевое решение: ~~настраиваемая
    бизнес-зона (`app.business-zone`, по умолчанию `Europe/Moscow`) во всех расчётах «сегодня»
    обоих сервисов~~; `TZ` для контейнеров либо явная зона у `@Scheduled` (п. 37).
    Частично закрыто 2026-12-03 (§7): бэкенд — свойство `app.business-zone` (env `BUSINESS_ZONE`,
    по умолчанию `Europe/Moscow`), `findDueToday` берёт «сегодня» в этой зоне через внедрённый
    `Clock`; kcr-ml — настройка `business_zone` (env `BUSINESS_ZONE`, по умолчанию
    `Europe/Moscow`, валидируется на старте) в `get_today`, используется и WebSocket-чатом.
    Осталось: `TZ` для контейнеров / явная зона у `@Scheduled` (п. 37).

56. **Фронтенд: устойчивость сессии и рендера.** (а) ~~в `api/ai.js` нет refresh по 401 (в отличие
    от `api/client.js`) — после 15 минут простоя AI-страницы показывают ошибку входа, пока какой-либо
    запрос к бэкенду не обновит пару токенов;~~ закрыт 2026-11-28: AI-запросы идут через общий
`apiFetch`, refresh по 401 тот же, что у остального API; (б) ~~сокет чата фиксирует токен при
подключении (соединение к kcr-ml открывает бэкенд по ticket'у, §5) — через 15 минут вызовы
инструментов падают с 401, нужно переподключение;~~ закрыто 2026-12-08 (§5, §9): tool-вызовы
чата аутентифицируются имперсонацией (`X-Internal-Token` + `X-Kcr-User-Id`, роль — из БД) —
WS-соединение больше не зависит от замороженного JWT; ~~для него требуется свежий токен;~~ закрыто
2026-11-28: каждое подключение берёт ticket через `apiFetch`, то есть со свежим токеном;
    (в) нет ErrorBoundary —
    любое исключение рендера даёт белый экран (уже случалось дважды); (г) ~~`ImportPage` рендерит
    все строки предпросмотра (для реального файла срезов — свыше 12 тыс. строк);~~ закрыто
    2026-12-03 (§9, §11.4): строки предпросмотра хранятся в сессии загрузки и выдаются постранично
    (`GET /api/v1/import/sessions/{id}/rows`); (д) фильтр периода
    в карточке — точное совпадение на сервере, а выглядит как поиск по подстроке; (е) карточка не
    показывает `dynamicsCategory`/`previousNotTransferred`, хотя API их отдаёт (критерий ТЗ
    «динамика относительно предыдущего среза»); (ж) в проекте нет ESLint, Prettier и тестов.
    Целевое решение: ErrorBoundary, пагинация/лимит таблиц предпросмотра,
    выбор периода из списка, колонка динамики, минимальный линт и юнит-тесты.

58. **Управление пользователями.** Кроме `GET /users` (админ) и bootstrap ничего нет: заблокировать
    оператора, сменить пароль или роль, удалить пользователя невозможно (FK от `refresh_tokens`,
    `clients.assignee_id`, `client_events.author_id`, `call_list_items.created_by_id` запрещают
    удаление) — скомпрометированный аккаунт действует вечно. Частично закрыто 2026-12-06 (§9,
    §11.4): администратор заводит учётные записи (`POST /api/v1/users` — username, displayName,
    email, роль) и массово освобождает клиентов пользователя (`POST /api/v1/clients/release-by-user`);
    включение/выключение, смена роли и пароля, `users.enabled`, ограничение символов username
    и `@LastModifiedDate` остаются открытыми. Целевое решение: `users.enabled` +
    проверка в `CustomUserDetails.isEnabled` (и в кэше конвертера), админ-эндпоинты
    включить/выключить/роль/сброс пароля, смена своего пароля, ограничение символов username
    (`[a-zA-Z0-9._-]`), `@LastModifiedDate` у `users`.

59. **Инфраструктура стенда и поставки.** (а) ~~нет CI — `./gradlew test`, `pytest`, `npm run build`
    нигде не выполняются автоматически, красные тесты п. 38 остались незамеченными~~ — ЗАКРЫТО
    2026-12-09: добавлен CI `.github/workflows/ci.yml` (триггеры push в develop/main + PR; фильтр
    по путям; backend/ml/frontend джобы, см. п. 21). Обязательность проверок при merge
    (branch protection с required status checks) — настройка на стороне GitHub, за пользователем;
    (б) в compose нет
    healthcheck у `app`/`ml`/`frontend` и политик `restart`, `ml` стартует сразу за `app`, не дожидаясь
    готовности; (в) образы не зафиксированы: `ollama/ollama:latest`, `nginx:alpine`, `node:22-alpine`,
    `ghcr.io/astral-sh/uv:latest` в Dockerfile kcr-ml — сборки невоспроизводимы; (г) в JDBC-URL
    compose нет `reWriteBatchedInserts=true` (многострочные INSERT — основной выигрыш `batch_size`
    для Postgres); (д) у бэкенда нет actuator/health (п. 19), `/health` kcr-ml не отражает
доступность бэкенда; (е) ~~комментарий в `docker-compose.yml` («…если таблица пользователей пуста»)
неточен — админ создаётся, когда нет ни одного ADMIN~~ (закрыт 2026-11-28 — комментарий исправлен,
§9); (ж) в корне репозитория лежит
    незакоммиченный `REVIEW_PROMPT_FOR_CLAUDE.md` с устаревшей копией кода. Целевое решение: CI с
    тремя job'ами, healthcheck + `restart: unless-stopped`, зафиксированные теги/digest, параметр
    URL, удалить файл.

64. **Импорт Excel: память объектной модели POI.** ~~`ClientExcelParser` и `SnapshotExcelParser`
    читают файл через `WorkbookFactory.create(InputStream)` (usermodel): книга целиком строится в
    памяти как XmlBeans-DOM, включая пустые ячейки. Замерено 2026-11-28: реальный файл клиентов
    (2,4 МБ, 5 877 строк × 66 колонок) — 293–323 МБ удержанной кучи; синтетический файл у лимита
    (9–10 МБ, 34 349 строк, 1,17 млн ячеек) — ~8,3 с, пик ~3,4 ГБ (удержанная — порядка 0,9 ГБ по
    пропорции ячеек, не мерилась). Лимит multipart — 10 МБ (§7), явного `-Xmx` у контейнера нет
    (куча = ¼ памяти хоста): файл у лимита требует гигабайтов кучи ради одной загрузки
    администратора — на небольшом хосте это OOM и паузы GC у всего приложения; лист, разжимающийся
    больше 100 МБ, POI отклоняет целиком (`RecordFormatException` → 400 `IMPORT_FILE_UNREADABLE`).
    Тот же реальный файл потоковым чтением (стенд: `XSSFReader` + SAX, значения строк в памяти):
    16 МБ удержанной кучи против 293 МБ, 0,50 с против 0,78 с (по одному прогону; в другой серии —
    1,2 против 2,0 с); синтетика — 2,3 с и 100 МБ. Целевое решение: потоковый читатель листов
    (SAX по `XSSFReader`) и облегчённые строки (номер + значения по колонкам) вместо POI
    `Row`/`Cell` — алгоритмы поиска шапки и колонок не меняются; `.xls` (HSSF) оставить на usermodel
    как запасной путь или снять с поддержки (на фронте `accept=".xlsx,.xls"`, реальных `.xls` нет) —
    решение; критерий приёмки — совпадение вывода парсеров на реальных файлах с текущим (сравнение
    по дайджесту). Альтернатива без переписки — лимит ~3–4 МБ (реальный файл клиентов 2,4 МБ) и
    явный `-Xmx` контейнера.~~ Закрыт 2026-12-14 (§9): .xlsx читается потоково — SAX по
    `XSSFReader` (`XlsxSheetReader` + лёгкая модель строк `SheetCell`/`SheetRow`/`SheetModel`),
    usermodel-адаптер сохранён для .xls и как эталон; выбор пути — по магии файла («PK» → SAX,
    иначе usermodel); `ExcelCells` переписан на модель строк, алгоритмы шапки/колонок не менялись.
    Паритет доказан: (а) 15/15 SHA-256 дайджестов `ParseResult` совпали с базлайном старого кода
    (реальные выгрузки + синтетика репо + 6 генератов, включая ошибочные контракты); (б) живое
    дифференциальное сравнение usermodel vs SAX на 67 файлах (57 .xlsx из локальной папки
    выгрузок, 4 файла репо, 6 синтетика): `ParseResult` обоих парсеров байт-в-байт равны,
    сравнено 1 474 173 ячейки / 92 482 строки (тип, значение, эффективный формат, date-флаг) —
    ноль расхождений. Куча на реальном файле 2,9 МБ: 404 МБ → 121 МБ занятой после парса
    (≈3,3 раза меньше). Три benign-отклонения SAX, парсер их не видит: пустой `inlineStr` даёт
    в модели null вместо «»; namespace-слепый матч «row» ловит `xdr:row`-анкеры OLE-объектов как
    фантомные пустые строки (на парсинг не влияют); на заведомо битых файлах класс исключения
    может отличаться (`NotOfficeXmlFileException`/сообщение xmlbeans) — оба семейства ловятся в
    `ClientUpsertService`/`SnapshotImportService` → тот же 400 `IMPORT_FILE_UNREADABLE`. Лимит
    multipart 10 МБ (§7) без изменений; явный `-Xmx` не потребовался.

65. **Retention файлов и строк применённых сессий загрузок.** `import_session_file.content`
    (bytea) и `import_row` сессий в статусе `APPLIED` не удаляются автоматически: строки
    намеренно остаются в staging-таблице как журнал загрузки, но без политики хранения обе
    таблицы растут неограниченно. Ориентир объёма: одна загрузка клиентов — файл ≈ 3 МБ плюс
    ≈ 6 тыс. строк по ≈ 0,5 КБ `payload` (jsonb) каждая. Целевое решение: настраиваемый срок
    retention и джоба очистки, удаляющая файл и строки применённых сессий старше него
    (заголовок сессии со счётчиками остаётся).

66. **Правка строки импорта: журнал правок.** Правка проблемной строки в предпросмотре
    (2026-12-04, `PUT …/sessions/{id}/rows/{rowId}/client|snapshot`) не логируется: кто, когда
    и что изменил — не сохраняется, прежний `payload` затирается, исходные значения строки
    остаются только в скачиваемом файле загрузки.

### P3 — качество (ревью 2026-11-28)

60. **Стиль кода.** AGENTS.md §2 требует скобки в стиле Аллмана; фактически стиль смешанный —
    Аллман в `WorklistService`, `WorklistController`, `CallListItemRepository`, `DynamicsService`,
    record'ах и сущностях, K&R — в `AuthController`, `SecurityConfig`, `ClientService`,
    `ClientController`, `StagePolicy`, сервисах `events/` и `imports/`. Целевое решение: выбрать
    один стиль и привести код механически (Spotless — п. 21) либо поправить AGENTS.md. Часть про
    язык комментариев снята 2026-11-28: комментарии удалены из кода и запрещены (AGENTS.md §2).

61. **Мёртвый и дублирующий код.** `RefreshTokenRepository.deleteByTokenHash` (не используется),
    `OpenPyxlExporter.build_exporter` и `TablePayload.row_width_error` (kcr-ml, не используются),
    параметр `admin` в `WorklistService.clearCallList` игнорируется,
    `SnapshotResponse.from` дублирует `DynamicsService.calculatePercent`, лишние импорты своего
    пакета (`ErrorResponse`, `GlobalExceptionHandler`), аннотации `@Index` на сущностях расходятся
    с миграциями (`idx_client_events_client_created` в V9 — с `DESC`, в аннотации — без).
    Целевое решение: удалить, аннотации привести к миграциям (`POOL_MIN_PERCENT` удалён
    2026-12-03 вместе с п. 55).

62. **Цикл пакетов `clients ↔ snapshots`.** `DynamicsService` и `DocumentTransferSnapshot`
    импортируют `clients.model.Client`, а `clients` импортирует `snapshots` (репозиторий, DTO,
    сервис). Целевое решение: `DynamicsService` принимает `Instant clientCreatedAt` вместо `Client`
    (цикл остаётся только на уровне FK сущности — это допустимо), правило направления — в AGENTS.md.

63. **Мелкие дефекты.**
    - ~~Параметр `search` в `GET /clients` и списке на обзвон не экранирует `%` и `_` — `search=%`
      возвращает всех (проверено)~~.
    - ~~`WorklistFilterRequest` не валидируется: отрицательный `minDebt`, порог свыше 100 принимаются~~.
    - `ClaimService`: ~~правка комментария претензии не логируется, переименование санкции теряет
      старое название в событии, переходы статусов не проверяются (цепочка из комментария V10 —
      только комментарий)~~, номер претензии исправить нельзя (иммутабелен, удаления нет).
    - Фронтенд: классы `btn-sm` и `checkbox-label` (`CallListPage`) не определены в `styles.css`;
      классы `event-<тип>` без стилей; ~~в `PrioritizePanel` (режим «По описанию» составления
      на `/call-list`, прежде страница `AiPrioritizePage`) чипы для значений `false` никогда
      не показываются~~ — закрыто 2026-12-06 (§9): чип строится по каждому присутствующему
      ключу критериев, включая `false`; `BriefSection` кэширует сводку до перезагрузки;
      `TodayPage` называет пустой список «просроченных», хотя включает и «на сегодня».
    - ~~kcr-ml: тело `INTERNAL_ERROR` без `timestamp`; неизвестные маршруты отдают стандартный
      `{"detail": …}` FastAPI вместо контракта; предупреждение pytest-asyncio о не заданном
      `asyncio_default_fixture_loop_scope`; `get_today` внедряемая зависимость, но WS-эндпоинт
      вызывает `date.today()` напрямую~~.
    - ~~`WorklistServiceTest` компилируется с замечанием об unchecked-операциях~~.
    - На этапе тестов данные клиентов (ИНН, контакты, комментарии звонков) уходят стороннему
      LLM-провайдеру — в эксплуатации только локальная модель либо согласование провайдера.
    Частично закрыто 2026-12-03 (§6, §9): экранирование `\`, `%`, `_` в поиске `GET /clients`
    и в фильтре списка на обзвон; `WorklistFilterRequest` валидируется (`minDebt` ≥ 0 и
    необязателен, процентные поля в [0, 100], `@Valid` в контроллере → 400 `VALIDATION_FAILED`);
    `ClaimService`: правка комментария записывается событием, при переименовании санкции событие
    несёт старое и новое название, переходы статусов проверяются по цепочке из шапки V10
    (претензия NEW → SENT → RECEIVED → SATISFIED | CANCELLED; санкция PLANNED → APPLIED |
    CANCELLED; прочее — 400 `VALIDATION_FAILED`); unchecked-замечание `WorklistServiceTest`
    убрано; kcr-ml: тело `INTERNAL_ERROR` с `timestamp`, неизвестный маршрут и неверный метод
    отдают контрактное тело (404 → `RESOURCE_NOT_FOUND`, 405 → статус 405 с кодом
    `VALIDATION_FAILED`), задан `asyncio_default_fixture_loop_scope`, WS-эндпоинт использует
    внедряемый `get_today`. Осталось: дефекты фронтенда, иммутабельный номер претензии и
    отправка данных клиентов внешнему LLM-провайдеру на этапе тестов (см. выше).

### Ранее: P2 — качество и готовность к нагрузке (ревью 2026-10-24/29)

Статусы сверены с кодом 2026-11-28 и дописаны в конце каждого пункта.

18. **Тесты.** Интеграционные тесты требуют локальный PostgreSQL — перевести на Testcontainers
    (`@ServiceConnection` + `PostgreSQLContainer`), CI станет герметичным. В
    `AuthFlowIntegrationTest` заменить парсинг JSON регулярками на JsonPath. Добавить слайсы
    `@WebMvcTest` (контроллеры) и `@DataJpaTest` (репозитории), AssertJ для ассертов, JaCoCo-порог
    на изменённый код. *Статус 2026-11-28:* открыто; JsonPath так и не введён, тесты идут в общую
    dev-БД и при падении посреди сценария оставляют там пользователей (сейчас 13 тестовых аккаунтов,
    включая ADMIN-роль). Уборка тестов идёт по префиксам кода KCR (`OPR%`, `CLM%`) и заденет
    реальные карточки, если в базе есть коды с такими префиксами; импорт-тесты своих клиентов не
    удаляют. `ClientApiIntegrationTest` с 2026-11-28 удаляет только созданные им строки по id
    (закрытие п. 38), остальные — нет.
19. **Наблюдаемость.** Логгеров в коде почти нет: добавить SLF4J в сервисы, аудит
    security-событий (login success/fail с username и IP). Подключить
    `spring-boot-starter-actuator` + Micrometer (экспорт в Prometheus); далее — JSON-логи
    (logstash-logback-encoder) и correlation-id. *Статус 2026-11-28:* открыто (логи — только
    в `GlobalExceptionHandler`, `RefreshTokenCleanupJob`, `AdminBootstrap`); без actuator нет
    и healthcheck для compose (п. 59).
21. **Сборка/CI/рантайм.** Spotless (palantir-java-format) + Error Prone (+ NullAway);
    GitHub Actions на PR (build + тесты); Dependabot/Renovate для зависимостей; переход на
    Java 21 LTS и `spring.threads.virtual.enabled=true` (виртуальные потоки для IO-bound
    нагрузки). *Статус 2026-12-10:* сделано — CI `.github/workflows/ci.yml` (push в develop/main и PR,
    backend/ml/frontend джобы, фильтр по затронутым путям, экшены запинены по SHA),
    фронтенд-тесты vitest в репо (джоба frontend, `npm test`), Spotless (palantir-java-format)
    + Error Prone в backend-джобе (`gradlew build`), Dependabot (`.github/dependabot.yml`:
    gradle, npm, uv, github-actions). Открыто: NullAway, Java 21 LTS
    и `spring.threads.virtual.enabled`.
33. **Bulk-удаления и батчинг вставок.** Производные `deleteBy…` Spring Data выполняют SELECT
    и построчные DELETE: logout и reuse-detection отзывают все токены пользователя по одному,
    ночная чистка сначала грузит в память все истёкшие строки. Перевести на
    `@Modifying @Query("delete from RefreshToken t where …")` (+ `clearAutomatically = true`),
    чистку — порциями (цикл с LIMIT), не одной длинной транзакцией; заодно удалить неиспользуемый
    `RefreshTokenRepository.deleteByTokenHash`. Для предстоящего upsert-импорта (§11.8, ~6k
    клиентов и ~12k срезов за файл) заранее включить батчинг: `hibernate.jdbc.batch_size` +
    `order_inserts`/`order_updates` + `reWriteBatchedInserts` драйвера Postgres; сам upsert —
    `INSERT … ON CONFLICT (kcr_code) DO UPDATE` (native) либо пакетный `JdbcTemplate.batchUpdate`.
    *Статус 2026-11-28:* батчинг вставок включён (2026-11-21: `batch_size=50`, `order_inserts`/
    `order_updates`, `saveAll`, sequence-генерация id — с 2026-11-28 один генератор на таблицу, п. 38 закрыт); bulk-удаления токенов,
    порционная чистка, `deleteByTokenHash`, `reWriteBatchedInserts` и upsert без SELECT+UPDATE —
    открыто.
34. **Индексы под поиск клиентов.** Поиск `lower(kcr_code) LIKE '%q%' OR lower(inn) LIKE '%q%'`:
    ведущий `%` и `lower()` не используют индексы (уникальный индекс `kcr_code` неприменим, по
    `inn` индекса нет) — при росте таблицы это первый seq scan в API. Код KCR и ИНН —
    идентификаторы: искать по префиксу/точно с функциональными индексами
    `(lower(kcr_code)) varchar_pattern_ops` и `(inn) varchar_pattern_ops`; для поиска по
    подстроке — расширение `pg_trgm` + GIN-индекс `gin_trgm_ops`. Одновременно read-методы
    сервисов пометить `@Transactional(readOnly = true)`. *Статус 2026-11-28:* read-методы
    помечены; индексы и экранирование LIKE-подстановок (п. 63) — открыто; N+1 по ответственным —
    п. 49.
35. **Антибрутфорс: покрытие и доверие X-Forwarded-For.** Бакет на пару username+IP не
    сдерживает массовую регистрацию с одного IP (каждый новый username — новый бакет), а при
    прямом доступе без доверенного прокси XFF подделывается и IP-часть ключа фиктивна.
    Добавить второй бакет IP-only на `register`
    (ключ — только IP, тот же Bucket4j), закрыть им же `/refresh` (перебор UUID нереален, но
    запрос дешёвый и безлимитный), доверие к XFF — явным конфигурационным флагом (по умолчанию
    выключено, свойство вида `app.security.trust-forwarded-for`); параметры — в конфигурацию по
    образцу п. 25. При появлении второго инстанса — общий store (Redis), как отмечено в §5.
    *Статус 2026-11-28:* открыто; за nginx стенда лимит фактически обходится (п. 46).
36. **Отзыв семейства refresh-токенов, а не всех токенов пользователя.** Повторное
    предъявление одного украденного ротированного токена сейчас отзывает все refresh-токены
    пользователя — страдают все устройства, хотя скомпрометировано одно семейство выдачи.
    Завести колонку `family_id` (корень — выдача в login; токены ротации наследуют семейство)
    с индексом; при reuse — `deleteByFamilyId` вместо `deleteByUser`. Атомарность не меняется:
    FOR UPDATE по-прежнему на строке предъявленного токена, удаление семейства — индексное.
    *Статус 2026-11-28:* открыто.

### Ранее: P3 — эволюция (ревью 2026-10-24/29)

22. **OpenAPI-контракт.** springdoc-openapi для описания `/api/v1/**` и генерации TS-клиента
    для `client/` (префикс `/api/v1/**` введён 2026-10-27 вместе с первым предметным эндпоинтом).
    *Статус 2026-11-28:* открыто; контракт kcr-ml описан вручную в его ARCHITECTURE.md.
24. **Сущности.** `Long id` вместо примитива `long` (новые сущности заводятся сразу на `Long`,
    например `Client`; остались `User` и `RefreshToken`); `equals`/`hashCode` по id; аудит-поля
    (`@EnableJpaAuditing`, `@CreatedDate`/`@LastModifiedDate`); `@Version` при первом сценарии
    конкурентных правок. *Статус 2026-11-28:* `@EnableJpaAuditing` + `@CreatedDate` сделаны
    (2026-11-08, `JpaAuditingConfig`; `@LastModifiedDate` — нет); остальное открыто; взятие
    клиента защищено условным UPDATE, а не `@Version`.
25. **Конфигурация.** `@ConfigurationProperties`-record (`JwtProperties`) вместо `@Value`-полей
    в `JwtService`/`RefreshTokenService`. *Статус 2026-11-28:* открыто (`@Value` также в
    `AuthRateLimiter`, `AccountLockoutService`, `AdminBootstrap`, `SecurityConfig`).
26. **Маппинг и структура пакетов.** MapStruct (compile-time, без рефлексии) для entity ↔ DTO,
    когда маппинг станет объёмным. *Статус 2026-11-28:* переход на package-by-feature выполнен
    полностью 2026-11-08 (PR #10, §3/§11.5) — из пункта осталось только MapStruct; цикл пакетов
    `clients ↔ snapshots` — п. 62.
37. **Эксплуатационный минимум рантайма.** Явная настройка HikariCP под инстанс Postgres
    (`maximum-pool-size`, `connection-timeout`, `leak-detection-threshold`), graceful shutdown
    (`server.shutdown=graceful` + `spring.lifecycle.timeout-per-shutdown-phase`) — деплой без
    обрыва обрабатываемых запросов, cron джобов — в явной зоне (`@Scheduled(zone = "UTC")`;
    сейчас зона сервера). Дополняет п. 19 (actuator/метрики). *Статус 2026-11-28:* открыто;
    зона «сегодня» — п. 54.

67. **Приоритизация → список на обзвон: идентификаторы клиентов и порядок закрепления.**
    (а) ~~kcr-ml отдаёт в каждом пункте приоритизации только `kcrCode`, поэтому при закреплении
    приоритизированной выборки фронтенд резолвит id клиента отдельным запросом
    `GET /api/v1/clients?search=<код>` на каждый код. Целевое решение: возвращать `clientId`
    в каждом пункте `POST /api/v1/ai/prioritize` (схема `PrioritizedItemOut` в
    `ml/src/kcr_ml/api/schemas/rest.py` и маппинг в `ml/src/kcr_ml/api/routes/prioritize.py`;
    `ClientView.id` в доменной модели ml уже есть) и убрать поиск на фронтенде~~ — закрыто
    2026-12-06 (§9): приоритизация отдаёт не выборку, а критерии отбора (схема `PrioritizedItemOut`
    удалена), поиск id по кодам KCR больше не нужен — фронтенд отправляет критерии как тело
    `POST /api/v1/worklist/preview` и затем `POST /api/v1/worklist/generate`, тем же путём,
    что режим «По фильтрам»;
    (б) ~~`WorklistService.generate` при сохранении списка пересортировывает клиентов по долгу
    (поле `position` у `call_list_items`), так что порядок приоритизации (балл) в закреплённом
    списке теряется. Целевое решение: сохранять заданный порядок при закреплении по
    `clientIds` либо хранить приоритет вместе с элементом списка~~ — снято 2026-12-06 (§9)
    как потерявшее смысл: приоритизация больше не ранжирует клиентов (балла нет), порядок
    в закреплённом списке единственный — по долгу.

68. **Ограничения фичи «типы клиента и дата начала работы» (2026-12-08, сознательные).**
    (а) `clients.work_start_date` нельзя стереть через API: в правке карточки
    (`PATCH /clients/{id}`) отсутствие поля = «не менять», отдельной команды «сбросить» нет —
    «нет данных» после заполнения вернуть нельзя; (б) авто-новичок в БД не хранится —
    вычисляется на чтении из `work_start_date` (менее 6 месяцев назад; ровно 6 — уже не
    новичок): в `client_client_types` лежат только ручные типы, ручной `NEWCOMER` автоматика
    не удаляет и не дублирует; выдача и фильтр реестра считают эффективный набор (ручные ∪
    авто-новичок); (в) при незаполненной дате `NEWCOMER_RISK` откатывается к `created_at`
    (появление в сервисе) — на таких записях ограничение п. 40(а) §10 сохраняется.

### Закрыто

Пункты 1–17, 20, 23, 27–32 (вся прежняя группа P1 «до первого продакшена») — закрыты в
2026-10-25 … 2026-11-03; пункты 38 и 39 — 2026-11-28 (39 снят: его посылка оказалась неверной);
пункты 42, 43, 55, 57 — 2026-12-03; пункт 45 — 2026-12-06 (регистрация закрыта, аккаунты
заводит администратор); пункт 41 — 2026-12-07 (кап 500 клиентов снят: аналитика и экспорт
читают весь справочник из `GET /clients/overview`, п. 41 оставлен на месте с пометкой закрытия;
2026-12-08 — аналитика стала нативными эндпоинтами бэкенда `/api/v1/analytics`, `/clients/overview`
удалён — §9).
Записи — в хронологии §9.

---

## 11. Требования из ТЗ и план домена (разбор ТЗ 2026-10-27)

Источник — техническое задание заказчика «ТЗ: сервис контроля передачи оригиналов документов
и коммуникации с клиентами КЦР» (команда Корпоративного центра регистрации СКБ Контур). Раздел —
план: по мере реализации его пункты переносятся в §3 (структура пакетов), §4 (доменная модель)
и §9 (текущее состояние), здесь остаётся только невыполненное. Терминология: в ТЗ продукт
называется «КЦР», в проекте закреплён латинский вариант KCR (`kcrCode`) — это один и тот же
идентификатор клиента, отдельное поле «код КЦР» не заводится.

### 11.1. Границы MVP

Входит (критерии готовности MVP из ТЗ):

- импорт базы клиентов из Excel — upsert по коду KCR без дублей; отсутствие клиента в файле
  не удаляет его из системы;
- импорт срезов состояния передачи документов за выбранный период и дату; предыдущие срезы
  сохраняются, никогда не перезаписываются;
- карточка клиента: текущее количество непереданных документов, история его изменения, динамика
  относительно предыдущего среза;
- фильтрация клиентов и формирование списка для работы операторов;
- атомарное взятие свободного клиента оператором (один клиент — один ответственный, если
  администратор явно не переназначил);
- сохранение результата звонка: комментарий, договорённость, срок со стороны клиента, дата
  следующего контакта;
- единая история каждого действия с датой, временем и автором;
- список клиентов, по которым наступил срок следующего действия;
- претензии и санкции (добавляет администратор);
- поиск клиента по коду KCR или ИНН;
- разграничение ролей: оператору доступны только функции работы с клиентами, административные —
  только администратору; роли `ADMIN`/`OPERATOR` соответствуют ролям ТЗ, администратор наследует
  возможности оператора;
- ИИ-помощник (входит в критерии готовности MVP): отвечает на вопросы по данным сервиса, формирует
  сводку по клиенту перед звонком и приоритетные выборки; строго read-only — не меняет данные,
  статусы, этапы и ответственных; приёмка — по контрольным сценариям.

Статус критериев на 2026-11-28 (✅ — работает; ⚠️ — работает с оговорками, указан пункт §10):

| Критерий | Статус |
|---|---|
| Импорт клиентов из Excel (upsert, без удаления отсутствующих) | ✅ (шум событий — п. 50) |
| Импорт срезов за период и дату, предыдущие сохраняются | ✅ (идемпотентность — п. 51) |
| Карточка: количество непереданных, история изменения, динамика к предыдущему срезу | ⚠️ срезы и история есть, колонка динамики в карточке не выводится (п. 56), сама категория — с оговорками (п. 40) |
| Фильтрация клиентов и формирование списка для операторов | ⚠️ список на обзвон есть; в общем списке клиентов нет долговых колонок и фильтров ТЗ (п. 52, остаток шага 4 §11.8) |
| Атомарное взятие (один клиент — один ответственный) | ✅ (границы — п. 44) |
| Сохранение результата звонка (комментарий, договорённость, сроки, следующий контакт) | ✅ |
| Единая история каждого действия с датой, временем и автором | ⚠️ ручные правки карточки и составление списка на обзвон не фиксируются (п. 52, 53) |
| Список клиентов с наступившим сроком следующего действия | ✅ (часовой пояс — п. 54) |
| Претензии и санкции (админ) | ✅ |
| Поиск по коду KCR или ИНН | ✅ |
| Разграничение ролей ADMIN/OPERATOR | ⚠️ в целом да; границы прав оператора — п. 44 (открытая регистрация закрыта 2026-12-06 — п. 45 закрыт, аккаунты заводит администратор) |
| ИИ-помощник (read-only, вопросы, сводка, приоритетные выборки, контрольные сценарии) | ⚠️ функционально готов; приоритизация с 2026-12-06 только извлекает критерии фильтра списка на обзвон — клиентов не сканирует (§9); аналитика и экспорт с 2026-12-08 — нативные эндпоинты бэкенда `/api/v1/analytics/*` и `POST /api/v1/analytics/export/xlsx` (домен `analytics/`, вне kcr-ml); сценарии живой моделью не прогнаны |

Не входит (архитектурно оставить место):

- шаблоны писем и генерация текста письма по шаблону — в MVP только ручное событие
  «Письмо отправлено»;
- интеграция с почтой — оператор копирует текст и отправляет через существующую почту;
- автоматическая отправка претензий — прямо исключена ТЗ;
- BI-дашборды и графики — достаточно таблицы, фильтров, счётчиков и выборок через ИИ-помощника;
- прямые интеграции с внутренними системами Контура — вход только через Excel; при этом
  Excel-импорт обязан быть заменимым на API-интеграцию без изменения модели данных (§11.6).

Спорные места ТЗ и решения по ним:

- ссылка на запись разговора заявлена и «основным сценарием», и «можно не делать» — делается
  сразу: это строковое поле `record_url` у события;
- ручное добавление ответа клиента из почты — покрывается событием-комментарием;
- «новичок»: в справочнике типов есть `ClientType.NEWCOMER` (из выгрузки), а в правилах динамики
  новичок — вычислимый признак «подключился < 6 месяцев назад»; для правил используется
  вычислимый по `clients.created_at` (см. §11.3), сверка с типом из выгрузки — вопрос 2 §11.7.
  Момент появления строки в этой БД не равен дате подключения клиента — последствия и решение
  в п. 40 §10. С 2026-12-08 расхождение в основном снято: NEWCOMER — полноценный тип клиента
  (задаётся из выгрузки, у клиента несколько типов сразу), а правила считают от «Дата начала
  работы» из выгрузки (`clients.work_start_date`), `created_at` остался фолбэком (§11.2).

### 11.2. Бизнес-правила

- **Отчётные периоды и срезы.** Период — квартал; срез фиксируется после первых 10 рабочих дней
  следующего за кварталом месяца, далее динамика анализируется раз в 1–4 недели (после
  автоматизации — раз в неделю). По одному периоду — несколько срезов. На один сертификат —
  2 документа (заявление и лист ознакомления), каждый считается отдельно: `total_documents` —
  число документов, а не сертификатов.
- **Порог 5%.** Клиент не включается в список на обзвон при доле непереданных < 5%, кроме
  «новичков». Это правило формирования пула, а не запрет на звонок: итоговое решение —
  за администратором. Доля считается от колонки «документов всего» выгрузки срезов (в реальной
  выгрузке Дубны она заполнена; файл без колонки, от которого нечего унаследовать, даёт неизвестную
  долю — клиент отфильтровывается, кроме новичков). Срез с датой раньше `created_at` больше не
  считается «новичком» (2026-12-03, п. 40(б) §10), но на свежей базе правило по-прежнему
  маскируется «новичками»: `created_at` — момент загрузки строки в БД, а не подключения
  (п. 40(а) §10, вопрос 2 §11.7). С 2026-12-08 базой правила служит `clients.work_start_date`
  («Дата начала работы» из выгрузки): заполненная дата отвязывает «новичка» от момента загрузки
  БД, при её отсутствии действует прежний фолбэк `created_at` (правило `NEWCOMER_RISK` —
  таблица ниже).
- **Категории динамики** — вычисляются при импорте среза (относительно предыдущего среза того же
  периода и истории периодов) и сохраняются в срезе; текущая категория клиента — категория
  последнего среза. Реализовано в `DynamicsService` — сравнение в пределах периода, точное
  правило — §4 (2026-12-03):

| Категория (`DynamicsCategory`) | Правило |
|---|---|
| `NO_DEBT` — все переданы | `not_transferred_documents = 0`, работы не требует |
| `FIRST_OCCURRENCE` — впервые появились | за прошлые периоды всё передано, за последний — долг (в т.ч. частичный) |
| `DECREASING` — уменьшается | меньше, чем в предыдущем срезе |
| `UNCHANGED_OR_GROWING` — не меняется/растёт | не уменьшился относительно предыдущего среза |
| `REAPPEARED` — повторное появление | цикл был завершён (всё передано), долг появился снова |
| `PERSISTENT` — сохраняется длительно | непереданные в нескольких периодах подряд |
| `NEWCOMER_RISK` — долг у новичка | дата начала работы < 6 месяцев назад (нет даты — появление в сервисе `created_at`) и есть долг (в т.ч. < 5%) |

- **Типы клиента и «новичок».** У клиента несколько типов одновременно (таблица
  `client_client_types`, `V17`; одиночная колонка `client_type` удалена, значения перенесены).
  NEWCOMER («Новичок») задаётся вручную — Excel «тип клиента» принимает несколько значений
  через запятую/точку с запятой (неизвестное значение — issue на строке) — и добавляется
  автоматически: дата начала работы менее 6 месяцев назад (ровно 6 — уже не новичок).
  Авто-новичок в БД не хранится, вычисляется на чтении и отображается один раз; фильтр реестра
  по типам действует по эффективному набору клиента (ручные ∪ авто-новичок). Правило
  `NEWCOMER_RISK` — таблица выше: от той же даты, без неё — от `created_at`.
- **Этапы работы.** Выявлены непереданные → первый звонок → ожидание согласованного срока →
  повторная проверка → второй звонок → ожидание → претензионная работа → работа с претензией
  и санкциями → завершение цикла. Этап работы и состояние передачи документов хранятся отдельно
  (прямое требование ТЗ); последовательность может отличаться по клиентам, циклы повторяются
  в следующих периодах.
- **Два срока договорённости.** Срок со стороны клиента (когда обещал передать) и дата следующего
  контакта (когда связываться) — оба фиксируются в событии звонка; второй обновляет
  `clients.next_contact_at`.
- **Идентификация клиентов.** Уникален только код KCR. ИНН обязателен, но не уникален: один ИНН
  с разными КПП и кодами KCR — разные клиенты; перезаключение договора = новый код KCR = новый
  клиент. Две строки с одним кодом KCR внутри одного файла — ошибка импорта с указанием причины.
- **Конкурентность взятия в работу.** Два оператора не могут одновременно взять одного клиента:
  один условный UPDATE (`... WHERE assignee_id IS NULL` — берётся любой свободный клиент,
  этап в условии не участвует, §11.4); `@Version` не нужен (п. 24 §10).
- **Аудит.** Любая мутация (звонок, письмо, комментарий, смена этапа, переназначение, загрузка
  данных, претензия, санкция) создаёт запись в истории клиента. История выдаётся хронологически
  от новых событий к старым.

### 11.3. Целевая модель данных

Доработка `clients` (миграция `V8__client_work_fields.sql`, реализовано 2026-11-08):

| Поле | Тип | Назначение |
|---|---|---|
| stage | enum `WorkStage`, not null (default `NOT_IN_WORK`) | этап работы — отдельно от состояния документов |
| assignee_id | FK `users`, nullable | ответственный оператор; null — не взят в работу |
| next_contact_at | DATE, nullable | следующий контакт (обновляется событием звонка) |
| created_at | TIMESTAMP, not null | появление в сервисе; с 2026-12-08 — фолбэк базы правила «новичок < 6 месяцев» (основная база — `work_start_date`) |

Доработка `clients` и типы клиента (миграция `V17`, реализовано 2026-12-08):

| Поле/таблица | Тип | Назначение |
|---|---|---|
| work_start_date | DATE, nullable (колонка `clients`) | «Дата начала работы» из выгрузки — база правила «новичок < 6 месяцев» и `NEWCOMER_RISK`; правит только админ (оператору — просмотр, попытка изменить — 403), стереть через API нельзя |
| client_client_types | таблица (client_id FK, тип — varchar + CHECK) | типы клиента множеством, любая комбинация `VIP`/`TECH_PARTNER`/`WORKS_VIA_MP`/`NEWCOMER`; значения одиночной колонки `clients.client_type` перенесены, колонка удалена; авто-новичок в таблице не хранится — вычисляется |

Доработка `document_transfer_snapshots` и `call_list_items` (миграция `V11__snapshot_dynamics_and_call_list.sql`, реализовано 2026-11-19):

| Поле | Тип | Назначение |
|---|---|---|
| dynamics_category | enum `DynamicsCategory`, nullable | категория динамики, вычисляется при импорте |
| previous_not_transferred | INT, nullable | значение предыдущего среза («изменение») — денормализация под списки |

Новая сущность `client_events` (реализована миграцией `V9__client_event.sql`, 2026-11-08) —
единая история клиента (сценарии 6, 9, 10, 12 ТЗ), см. §4:

| Поле | Тип |
|---|---|
| id, client_id FK, author_id FK `users`, created_at | служебные |
| type | enum `ClientEventType`: `CALL`, `LETTER_SENT`, `COMMENT`, `STAGE_CHANGED`, `ASSIGNEE_CHANGED`, `IMPORT`, `CLAIM`, `SANCTION` |
| comment | текст, общий для всех типов |
| call_result | enum `CallResult`, только для `CALL` |
| agreement | текст договорённости, только для `CALL` |
| client_deadline | DATE — срок со стороны клиента |
| next_contact_at | DATE — дата следующего контакта |
| record_url | ссылка на запись разговора |

Новые сущности `claims` и `sanctions` (реализованы миграцией `V10__claim_sanction.sql`,
2026-11-08, см. §4): претензия — client FK, номер, дата, номер связанного инцидента, дата
получения клиентом, статус `ClaimStatus`, комментарий; санкция — claim FK, название, статус
применения `SanctionStatus`. Мутации претензий и санкций дублируются событиями
`CLAIM`/`SANCTION` в общей истории клиента.

`letter_templates` в MVP не включается (§11.1); при появлении — тривиальная таблица, модель
не меняет.

Enum'ы — все `@Enumerated(STRING)`, varchar + CHECK по списку значений (как `ClientType`):
`WorkStage` (`NOT_IN_WORK → IN_POOL → FIRST_CALL → WAITING_CLIENT_DEADLINE → RECHECK →
SECOND_CALL → CLAIM_WORK → COMPLETED`; `IN_POOL` — «администратор отобрал в общий пул, оператор
ещё не взял»; набор принят, правила смены — по ролям, см. §4), `DynamicsCategory` (§11.2,
реализована 2026-11-19 — `snapshots/DynamicsService`), `ClientEventType`, `CallResult`,
`ClaimStatus`, `SanctionStatus` (справочники приняты 2026-11-08, см. §4).

Генерация первичных ключей — §4: для трёх крупных таблиц с `V12`/`V13` единственный генератор id —
sequence с шагом 50 (ради батчинга при импорте), для остальных — `IDENTITY`.

### 11.4. REST API (реализовано на 2026-11-28)

Префикс `/api/v1/**`. Все эндпоинты, кроме отмеченных как публичные, требуют аутентификации;
доступ — `@PreAuthorize` по ролям (`SecurityConfig` гарантирует «по умолчанию закрыто»).
Тело ошибок — единый контракт §6.

Аутентификация и пользователи:

| Метод и путь | Доступ | Назначение |
|---|---|---|
| ~~`POST /api/v1/auth/register`~~ | — | удалён (2026-12-06, п. 45 §10): самостоятельной регистрации нет — аккаунты заводит администратор (`POST /users` ниже); отвечает 404 |
| `POST /api/v1/auth/login` | публичный | вход, пара токенов (§5) |
| `POST /api/v1/auth/refresh` | публичный | ротация refresh-токена с reuse-detection (§5) |
| `POST /api/v1/auth/logout` | аутентифицирован | отзыв всех refresh-токенов пользователя, 204 |
| `GET /api/v1/users` | админ | справочник пользователей (id, username, `displayName` с 2026-12-06, role) для переназначения и страницы `/admin` |
| `POST /api/v1/users` | админ | создание учётной записи (2026-12-06): `username` (3–50), `password` (8–100), `displayName` (1–100), `email` опционален, `role` `OPERATOR`/`ADMIN` (по умолчанию `OPERATOR`); 201 → `UserResponse{id, username, displayName, role}`; занятый username/email → 409 `USERNAME_ALREADY_TAKEN`/`EMAIL_ALREADY_TAKEN` |

С 2026-12-06 user-facing поля ответов отдают публичное имя вместо username:
`ClientResponse.assigneeDisplayName`, `CallListClientResponse.assigneeDisplayName` и
`addedByDisplayName`, `CallListSummaryResponse.updatedByDisplayName`,
`EventResponse.authorDisplayName`, `ImportSessionResponse` — displayName-варианты
`createdBy/appliedBy/rejectedBy` (JWT-claim `display_name`, §5; вход — по username).

Клиенты и работа с ними:

| Метод и путь | Доступ | Назначение |
|---|---|---|
| `GET /api/v1/clients` | обе | страница: `search` (код KCR/ИНН, подстрока), `clientType` (с 2026-12-08 — отбор по эффективному набору типов клиента: ручные ∪ авто-новичок), `kcrActive`, `kcrBlocked`, `flag`, `stage`, `assigneeId`, `unassigned`, `page`/`size` (≤ 100), `sortBy` (`id`, `kcrCode`, `inn`, `organizationName`, `stage`, `nextContactAt`), `sortDir` |
| `GET /api/v1/clients/{id}` | обе | карточка `ClientResponse`: поля клиента, этап, ответственный, `nextContactAt`, `createdAt`; с 2026-12-08 также `clientTypes` (набор типов), `workStartDate` и вычисляемый `isNewcomer` (авто-новичок) |
| `POST /api/v1/clients` | админ | создание карточки; дубль кода KCR → 409 |
| `PATCH /api/v1/clients/{id}` | админ | правка карточки, «null = не менять», `kcrCode` неизменяем; историю не пишет (п. 53 §10); `workStartDate` (2026-12-08) — эндпоинт админский, операторская попытка правки даёт 403 `ACCESS_DENIED`, отсутствие поля в запросе = «не менять», стереть дату через API нельзя (п. 68 §10) |
| `POST /api/v1/clients/{id}/take` | обе | атомарно взять клиента в работу: любой клиент без ответственного на любом этапе, один условный UPDATE (`WHERE assignee_id IS NULL`); при текущем этапе `NOT_IN_WORK`/`IN_POOL` этап становится `FIRST_CALL`, рабочий этап сохраняется; события — «Взят в работу: …» всегда и «Этап: … → FIRST_CALL» только при фактической смене этапа; отказы — `CLIENT_ALREADY_TAKEN`, `CLIENT_NOT_FOUND` (п. 44 §10) |
| `PATCH /api/v1/clients/{id}/assignment` | админ | `assigneeId` — назначить; `null` — освободить |
| `POST /api/v1/clients/release-by-user` | админ | массовое освобождение (2026-12-06): тело `{userId}` — одним bulk UPDATE снимается ответственный (`stage` не меняется), на каждый клиент пишется `ASSIGNEE_CHANGED` с автором-администратором, одна транзакция; ответ `{userId, releasedCount}`; ноль клиентов — 200 с 0; неизвестный пользователь — 404 `USER_NOT_FOUND` |
| `PATCH /api/v1/clients/{id}/stage` | обе | смена этапа по `StagePolicy` (оператор — рабочие этапы своих клиентов), необязательный `comment` |
| `GET /api/v1/clients/{id}/snapshots` | обе | срезы по датам; необязательный `reportingPeriod` — точное совпадение |
| `GET /api/v1/snapshots` | обе | bulk-выборка срезов (2026-12-03, п. 41 §10): `clientIds` — до 500 id за запрос, необязательные `from`/`to` (ISO-даты, включительно); ответ — массив `{clientId, snapshots[]}` по клиентам, у которых срезы есть, упорядочено по clientId и дате среза; элементы срезов — той же формы, что в `GET /clients/{id}/snapshots` |
| `GET /api/v1/clients/{id}/events` | обе | история, новые → старые, пагинация |
| `POST /api/v1/clients/{id}/events` | обе | ручное событие `CALL`/`LETTER_SENT`/`COMMENT`; `CALL` требует `callResult`, может задать `nextContactAt` и сменить `stage`; оператор — только клиент, где он ответственный, админ — любой, иначе 403 `ACCESS_DENIED` (п. 44 §10); `recordUrl` — только http(s) (`VALIDATION_FAILED`, п. 48 §10) |
| `GET /api/v1/clients/{id}/claims` | обе | претензии с вложенными санкциями |
| `POST /api/v1/clients/{id}/claims` | админ | регистрация претензии |
| `PATCH /api/v1/claims/{id}` | админ | `status`, `receivedByClientAt`, `incidentNumber`, `comment` (null = не менять) |
| `POST /api/v1/claims/{id}/sanctions` | админ | добавление санкции |
| `PATCH /api/v1/sanctions/{id}` | админ | `status`, `name` (null = не менять) |
| `GET /api/v1/clients/taken-in-work` | обе | клиенты, взятые в работу в диапазоне дат (2026-12-06, для инструмента чата ml `find_taken_in_work`): необязательные `from`/`to` (ISO-даты) и `limit` (по умолчанию 200, максимум 500); факт «взят в работу» отдельным полем не хранится и восстанавливается по событиям — `client_events` типа `ASSIGNEE_CHANGED` от действия «Взять в работу» (у событий нет структурного payload со старым значением — факт «взяли в работу» определяется текстовым префиксом «Взят в работу: » (LIKE), константа `TAKE_COMMENT_PREFIX` в `ClientService`, общая для писца и читателя; переназначение и освобождение пишут другие тексты); ответ — `clientId`, `kcrCode`, `clientName`, `inn`, `takenAt`, `takenBy` (displayName автора), текущие `stage`/`assigneeName`/`inWork`, `currentUntransferredPercent` (последний срез, та же логика и округление, что у карточки клиента; null при total ≤ 0) и `openClaimsCount` («незакрытые» = `NEW`/`SENT`/`RECEIVED`) |
| `GET /api/v1/claims` | обе | кросс-клиентский список претензий (2026-12-06, для инструмента чата ml `find_open_claims`): каждая претензия с `kcrCode`/`clientName` клиента; необязательный `status` — comma-выборка из `NEW`, `SENT`, `RECEIVED`, `SATISFIED`, `CANCELLED` (без параметра — все статусы; «незакрытые» = `NEW`/`SENT`/`RECEIVED`) и `limit` (по умолчанию 200, максимум 500) |
| ~~`GET /api/v1/clients/overview`~~ | — | удалён 2026-12-08: аналитика и экспорт kcr-ml переведены на нативные эндпоинты `/api/v1/analytics/**` (таблица ниже), после чего обзорный эндпоинт потерял всех потребителей (`ClientAnalyticsController`/`ClientAnalyticsService` удалены); путь перехватывает шаблон `/{код клиента}` `ClientController` — 400 `INVALID_REQUEST_PARAMETER` («overview» отвергается как невалидный код), данных эндпоинт не отдаёт. История — §9 (записи 2026-12-06/07) |

Рабочие списки:

| Метод и путь | Доступ | Назначение |
|---|---|---|
| `GET /api/v1/worklist/today` | обе | «сегодня нужно»: `next_contact_at <= сегодня`; оператору — свои, админу — все; пагинация |
| `POST /api/v1/worklist/preview` | админ | предпросмотр списка на обзвон по `WorklistFilterRequest` (`search`, `clientType`, `hasDebt`, `minDebt`, `minUntransferredPercent`, `maxUntransferredPercent`, `lowDynamics`, `dynamicsCategory`, `clientIds`, с 2026-12-06 также `clientTypes`, `excludeClientTypes`, `dynamicsCategories`, `inWork`, `assigned`, `nextContactOverdue` — `null`/пустой список = условие не применяется; сами условия по типам с 2026-12-08 применяются к набору типов клиента); ответ — список `CallListClientResponse` без пагинации |
| `POST /api/v1/worklist/generate` | админ | заменяет закреплённый список отобранными клиентами (`NOT_IN_WORK` → `IN_POOL` + событие), возвращает сводку `CallListSummaryResponse` |
| `GET /api/v1/worklist/call-list` | обе | закреплённый список: позиции, кто и когда составил |
| `DELETE /api/v1/worklist/call-list` | админ | очистить список, 204 |

С 2026-12-06 у `WorklistFilterRequest` (оба эндпоинта — `preview` и `generate`) есть ещё одно
необязательное Boolean-поле `hadUntransferredDocuments` (`null` — условие не применяется):
«у клиента существовал срез с not_transferred_documents > 0». Вместе с существующим
`minUntransferredPercent` оно отвечает на вопрос «были неотправленные документы и сейчас >10%»
(например, `hadUntransferredDocuments=true` + `minUntransferredPercent=10`). При этом
`minUntransferredPercent` намеренно пропускает клиентов с категорией динамики `NEWCOMER_RISK`
(«Долг у новичка») — существующая семантика списка на обзвон; помощник предупреждает об этом
в ответах.

Импорт (multipart, часть `file`, до 10 МБ; Apache POI; парсеры-адаптеры — §3, §11.6):

| Метод и путь | Доступ | Назначение |
|---|---|---|
| `POST /api/v1/import/clients/preview` | админ | предпросмотр: файл разбирается один раз, в одной транзакции создаётся сессия `PREVIEWED` со строками и файлом; ответ — `ImportSessionDetailResponse` (карточка сессии + признак устаревания `stale`) |
| `POST /api/v1/import/snapshots/preview` | админ | то же для срезов; `snapshotDate` (ISO-дата) и `reportingPeriod` (свободный текст) сохраняются в сессии; в файле ровно один лист, импортируется независимо от имени, иначе 400 `IMPORT_SINGLE_SHEET_REQUIRED` |
| `GET /api/v1/import/sessions` | админ | история загрузок: постранично, новые первыми; фильтры `status`, `mine` (загрузки текущего пользователя) |
| `GET /api/v1/import/sessions/{id}` | админ | карточка сессии: заголовок, skipped-листы, счётчики по действиям, авторы и времена, признак устаревания `stale` |
| `GET /api/v1/import/sessions/{id}/rows` | админ | строки сессии по `row_no`, постранично; фильтр `action` (список через запятую) |
| `PUT /api/v1/import/sessions/{id}/rows/{rowId}/client` | админ | правка проблемной строки (`ISSUE`/`SKIPPED`/`UNMATCHED`) сессии `PREVIEWED` (2026-12-04): тело `ImportClientRowRequest` заменяет команду (`payload`), строка переклассифицируется по текущей базе тем же `plan`, обновляются `action`, `kcr_code`, `target_client_id`, `resolved_total`, `message` и счётчики сессии, остальные `ISSUE`-строки того же листа и той же строки файла удаляются; `previewedAt` не меняется; ответ — обновлённый `ImportRowResponse` (с `id`, `clientCommand`, `snapshotCommand`); правила и коды ошибок — §4, §6 |
| `PUT /api/v1/import/sessions/{id}/rows/{rowId}/snapshot` | админ | то же для сессий `SNAPSHOTS`, тело `ImportSnapshotRowRequest`; счётчики — целые неотрицательные, `notTransferredDocuments` ≤ `totalDocuments`; дату среза и отчётный период сессия берёт из себя, не из запроса |
| `POST /api/v1/import/sessions/{id}/apply` | админ | применение по сессии: блокировка строки; статус `APPLIED`/`REJECTED` → 409 `IMPORT_SESSION_ALREADY_APPLIED`/`IMPORT_SESSION_REJECTED`; план перестраивается по текущей базе, расхождение с сохранённой классификацией строк → 409 `IMPORT_SESSION_STALE` без записи; события `IMPORT` пишет подтверждающий (номер загрузки в комментарии) |
| `POST /api/v1/import/sessions/{id}/refresh` | админ | пересчёт превью (только `PREVIEWED`): классификация строк и счётчики перезаписываются по текущей базе, обновляется `previewedAt` |
| `POST /api/v1/import/sessions/{id}/discard` | админ | отзыв (только `PREVIEWED` → `REJECTED`): строки и файл удаляются сразу, остаются заголовок и счётчики |
| `GET /api/v1/import/sessions/{id}/file` | админ | скачивание исходного файла загрузки: `Content-Disposition: attachment` с именем по RFC 5987, `X-Content-Type-Options: nosniff` |

Запланированные, но не реализованные: `GET /api/v1/worklist/available` (свободные клиенты пула —
пока оператор берёт из `GET /worklist/call-list`) и `GET /api/v1/stats/summary` (счётчики по
категориям динамики — сейчас kcr-ml считает их сам из `GET /clients/overview`; п. 41 §10
закрыт 2026-12-07; 2026-12-08: реализовано иначе — счётчики отдаёт нативный бэкендовый
`GET /api/v1/analytics/summary`, аналитика выведена из kcr-ml, `/stats/summary` как таковой
не заведён). Долговые колонки и фильтры ТЗ
в `GET /clients` (состояние передачи, количество/доля непереданных, наличие претензии, период,
новое/повторное появление) — остаток шага 4 §11.8.

ИИ-помощник (с 2026-11-28 обслуживается самим бэкендом — домен `ai/` (§3), который после
аутентификации и проверки прав проксирует запрос в kcr-ml / релеит WebSocket; полный контракт
kcr-ml — его ARCHITECTURE.md §7). Whitelist REST-маршрутов — 3: `POST /api/v1/ai/chat/ticket`,
`GET /api/v1/ai/clients/{id}/brief`, `POST /api/v1/ai/prioritize` — плюс relay
`WS /api/v1/ai/chat?ticket=…` (аналитика и export/xlsx удалены из whitelist 2026-12-08 —
переведены на нативные эндпоинты бэкенда, таблица ниже). Права: чат, brief — обе роли;
prioritize — только ADMIN (`hasRole('ADMIN')`: оператору бэкенд отвечает 403, запрос в kcr-ml
не уходит). Ответ kcr-ml пробрасывается как есть, его ошибки — тоже; недоступность kcr-ml или
отклонённый внутренний токен — 503 `AI_SERVICE_UNAVAILABLE`; неизвестный маршрут
`/api/v1/ai/**` — 404 `RESOURCE_NOT_FOUND`. Изменяющих эндпоинтов у ИИ нет архитектурно.
Kcr-ml читает этот бэкенд только GET: `/clients` (постранично — поиск клиента в чате),
`/clients/{id}`, `/snapshots`, `/clients/{id}/snapshots`, `/clients/{id}/events`,
`/clients/{id}/claims`, `/worklist/today`, с 2026-12-06 также `/clients/taken-in-work` и
кросс-клиентский `/claims` (§9); `/clients/overview` удалён 2026-12-08 вместе с переводом
аналитики и экспорта на нативные эндпоинты.

Аналитика и xlsx-экспорт (2026-12-08, домен `analytics/` — нативная замена удалённых
ml-маршрутов `GET /ai/analytics/*` и `POST /ai/export/xlsx`; агрегации считает Java —
`AnalyticsService`: категория клиента = категория последнего среза (`DynamicsService`),
percent-фолбэк как в `SnapshotResponse`, «сегодня» — `BusinessDateService.today()`;
контракт camelCase, `generatedAt`/`scanned`/`truncated` больше не отдаются — фронт их не читал):

| Метод и путь | Доступ | Назначение |
|---|---|---|
| `GET /api/v1/analytics/summary` | обе | сводка по категориям динамики — нативная замена планировавшегося `GET /stats/summary` |
| `GET /api/v1/analytics/dynamics` | обе | «Динамика по периодам»: группировка по строке `reportingPeriod`, ключи серий — имена enum `DynamicsCategory` (UPPERCASE) |
| `GET /api/v1/analytics/top-debt` | обе | топ по доле непереданных |
| `GET /api/v1/analytics/operators` | обе | нагрузка операторов; в ответе добавлен `operatorId` |
| `POST /api/v1/analytics/export/xlsx` | админ | тело `{kind: table|analytics_summary|analytics_dynamics|analytics_top_debt|analytics_operators, title?, table?}`, ответ — xlsx-байты; книгу пишет Apache POI (`XlsxWriter`): листы «Категории динамики», «Этапы работы», «Итоги», «Динамика по периодам», «Топ по доле непереданных», «Нагрузка операторов», passthrough таблицы, нейтрализация формульной инъекции |

С 2026-12-06 kcr-ml читает бэкенд ещё тремя read-only методами — `GET /api/v1/clients/taken-in-work`,
кросс-клиентский `GET /api/v1/claims` и фильтр `hadUntransferredDocuments` в
`POST /worklist/preview` (§9). Инструменты чата kcr-ml (tool-calling) с той же даты:
`build_client_brief` — краткая история клиента перед звонком, переиспользует детерминированный
сборщик фактов сводки (UC-2); `find_taken_in_work(from, to)`, `find_open_claims(statuses)` и
`find_untransferred_documents(min_percent)` — поверх новых методов `DataSourcePort`/
`BackendApiDataSource`. Read-only не нарушен: новые методы — GET, кроме read-only запроса
`POST /worklist/preview` (мутаций нет, тело запроса используется только для фильтров); детали
инструментов — ARCHITECTURE.md kcr-ml.

Письма клиентам (2026-12-06, домен `emails/`): на все операции — админ или ответственный клиента
(`EmailAccessPolicy`); оператору чужого клиента — 403 `EMAIL_ACCESS_FORBIDDEN`. Черновики клиента —
`EmailDraftResponse` (id, clientId, templateCode, templateName, recipientEmail, subject, body,
status, createdAt, sentAt):

| Метод и путь | Доступ | Назначение |
|---|---|---|
| `GET /api/v1/email-templates` | обе | справочник шаблонов: сырые `subject` с `{{…}}`, метаданные ручных полей `extras` (ключ, лейбл, обязательность; с 2026-12-07 только `deadline` у CALL_SUMMARY), блока `defaults` больше нет |
| `POST /api/v1/clients/{id}/emails/drafts` | свои/админ | составление черновика в одной транзакции: шаблон по `code`, получатель, ручной `deadline` (CALL_SUMMARY), facts без ссылок/адресов (`contactFullName` — из `clients.manager`, `period` — из последнего среза; правила — §4) → kcr-ml `POST /api/v1/ai/letters/fill`, проверка `LetterIntegrityValidator` (провал — 502 `LETTER_FILL_INVALID`, черновик не сохраняется), сохранение `PENDING`; 201 → `EmailDraftResponse` |
| `GET /api/v1/clients/{id}/emails/drafts` | свои/админ | последние 20 черновиков клиента, новые раньше |
| `POST /api/v1/clients/{id}/emails/drafts/{draftId}/send` | свои/админ | отправка SMTP (`text/plain;charset=UTF-8`, From = `app.mail.from`): не-`PENDING` — 409 `EMAIL_DRAFT_ALREADY_SENT`, SMTP не настроен (`app.mail.enabled=false`) — 503 `MAIL_NOT_CONFIGURED`; успех — `SENT`, `sentAt` |

Обращение к kcr-ml `POST /api/v1/ai/letters/fill` при составлении идёт с бэкенда напрямую через
`ai/MlServiceClient` (внутренний токен + заголовки личности) — в браузерный whitelist выше оно не
входит; контракт ручки — §7 ARCHITECTURE.md kcr-ml. Перед вызовом LLM kcr-ml проверяет, что у
каждого плейсхолдера шаблона есть непустое значение: пустая env-переменная (`DOXI_URL`,
`DOCS_INSTRUCTION_URL`, `COURIER_ADDRESS`, `POST_ADDRESS`) — HTTP 500 с именем переменной,
любой другой отсутствующий факт — 422; ответ LLM обязан дословно содержать использованные
env-значения — иначе ретрай и 502 `LLM_INVALID_RESPONSE`.

### 11.5. Целевая структура пакетов

По п. 26 §10 при появлении второго домена — переход на package-by-feature (импорт, события,
претензии, ИИ — отдельные домены). Выполнен полностью 2026-11-08 (ветка
`refactor/package-by-feature`): домен «клиенты» — `clients/` с `events/` (вопрос 6 §11.7
закрыт), домены `auth/` и `users/` (users выделен из auth: справочник пользователей +
AdminBootstrap), `snapshots/`, сборка `imports/` целиком и контракт ошибок `common/error/`.
Актуальное дерево — §3; расхождений с ним больше нет. `ai/` заводится вместе с кодом
ИИ-фасада. Правила слоёв внутри пакетов не меняются (§3).

### 11.6. Заменяемость Excel-импорта на API

Требование ТЗ: позднее Excel-импорт заменяется API-интеграцией без изменения модели данных
и пользовательских сценариев. Следствия:

- парсинг Excel — тонкий адаптер, выдающий те же командные DTO, что выдаст будущий API-клиент:
  `ClientUpsertCommand`, `SnapshotCreateCommand`;
- upsert, категоризация, создание событий живут в сервисном слое и не знают об источнике данных;
- маппинг колонок шаблона Excel — конфигурация адаптера, а не модели.

### 11.7. Открытые вопросы к заказчику

1. ~~Точный список этапов работы и допустимые переходы — набор `WorkStage` в §11.3
   предварительный.~~ Решение по проекту 2026-11-08: набор принят, порядок переходов не
   контролируется (последовательность отличается по клиентам, §11.2); права — по ролям
   (`StagePolicy`): админ — любой этап, оператор — рабочие этапы своих клиентов. Уточнение
   списка у заказчика остаётся открытым в части формулировок. Дополнительно нужно решение по
   проекту: что происходит с этапом при взятии клиента и с ответственным при возврате клиента
   в `NOT_IN_WORK`/`COMPLETED` (п. 44 §10).
2. «Новичок»: подтверждение расчёта по дате появления в сервисе (6 месяцев) и его сверка с типом
   `NEWCOMER` из выгрузки (база — `clients.created_at`, реализовано в V8 и `DynamicsService`).
   Стало критичнее: `created_at` — момент загрузки строки в эту БД, а не подключения клиента
   (п. 40 §10) — нужно поле с датой подключения в выгрузке либо иное правило.
   *(дополнение 2026-12-08)* поле нашлось — «Дата начала работы»: с 2026-12-08 она хранится в
   `clients.work_start_date` и служит базой правила «новичок» и `NEWCOMER_RISK` (фолбэк —
   `created_at`); открытым остаётся подтверждение, что эта дата — корректная дата подключения.
3. ~~Справочники: результаты звонка (`CallResult`), статусы претензии (`ClaimStatus`), доступные
   санкции и статусы их применения (`SanctionStatus`).~~ Наборы приняты 2026-11-08 (§4);
   расширение — миграцией CHECK-констрейнта. Справочник доступных санкций (названия) не
   определён — название санкции свободный текст. Открыто: обязательны ли переходы статусов
   претензии по цепочке (п. 63 §10).
4. Формат Excel-шаблонов импорта клиентов и срезов, включая исторические данные (заказчик
   приводит их к единому формату). Частично закрыт 2026-10-27 парсерами по реальным выгрузкам
   Дубны (§9): заголовок в строке 2; у клиентов коды лежат в колонке A без заголовка при пустой
   колонке «Код КЦР», карточные колонки (Название/ИНН/КПП/менеджеры) не заполнены; у срезов
   период = имя листа, дата среза — только в имени файла. Открыто: единый шаблон, источник ИНН
   и названия организации (в текущей выгрузке их нет, а `clients.inn` NOT NULL — для upsert
   потребуется решение: договорённость о заполнении шаблона или смягчение ограничения),
   исторические данные.
5. ~~ИИ-помощник: где живёт LLM (прокси-эндпоинт бекенда с ключом из окружения или отдельный сервис
   в `ml/` монорепо), модель и бюджет; состав контрольных сценариев приёмки.~~ Решено по проекту
   2026-11-08: LLM живёт в отдельном сервисе `ml/` (PR #9); на этапе тестов — API-провайдер, в
   проде — локальная модель (открытые вопросы — ARCHITECTURE.md kcr-ml, §16), состав контрольных
   сценариев — там же, §14. Открыто для заказчика: допустимость передачи данных клиентов
   стороннему провайдеру и бюджет на этапе тестов.
6. ~~(решение по проекту, не заказчику) Переход на package-by-feature (§11.5).~~ Выполнен
   полностью 2026-11-08: `clients/`, `auth/`, `users/`, `snapshots/`, `common/error/`
   (§3/§11.5).
7. *(добавлен 2026-11-28)* ~~Откуда брать «всего документов» за период: в выгрузке срезов колонки
   нет, без неё доля непереданных и порог 5% не считаются (п. 39 §10). Варианты: колонка «Всего»
   в шаблоне срезов, импорт итогов из выгрузки клиентов, ручной ввод.~~ Снят 2026-11-28: в
   реальной выгрузке срезов колонка есть — «документов всего» (D), парсер читает её с 2026-10-27;
   посылка вопроса и пункта 39 была ошибкой ревью (запись в хронологии §9). Для единого шаблона
   (вопрос 4) колонка «Всего» остаётся обязательной.
8. *(добавлен 2026-11-28)* Политика доступа: ~~нужна ли самостоятельная регистрация операторов или
   пользователей заводит администратор (п. 45 §10)~~ решено 2026-12-06 — самостоятельной
   регистрации нет, пользователей заводит администратор (п. 45 закрыт); может ли оператор брать клиентов вне списка,
   составленного администратором, и фиксировать события на чужих клиентах (п. 44 §10).
9. *(добавлен 2026-11-28)* Повторный импорт того же файла за тот же период и дату — отклонять
   или заменять ранее загруженные срезы той же даты (п. 51 §10).

### 11.8. Порядок внедрения

0. **Предпосылки из §10**, критичные для ТЗ-функционала: ~~аудит-поля (`@EnableJpaAuditing`,
   `@CreatedDate`)~~ — закрыто 2026-11-08 (`JpaAuditingConfig`, V8); пп. 7, 11 и префикс п. 22 —
   2026-10-27 вместе с CRUD клиентов.
1. **Операторский цикл** — ✅ готово (2026-11-08, ветка `feature/operator-cycle`, §9):
   `V8` (поля процесса) + `V9` (`client_events`); создание и выдача событий (звонок обновляет
   `next_contact_at`/stage), `take`/`assignment`/`stage` с атомарностью взятия,
   `GET /worklist/today`; фронтенд — «Сегодня», карточка с историей и претензиями. Границы прав
   оператора — п. 44 §10.
2. **Динамика** — ✅ готово (`V11` + `DynamicsService`, 2026-11-19): детерминированный расчёт
   7 категорий (§11.2), колонки `dynamics_category` и `previous_not_transferred`, расчёт при
   импорте срезов (`SnapshotImportService`). Оговорки — п. 40 §10.
3. **Excel-импорт** — ✅ готово: парсеры-адаптеры клиентов и срезов (2026-10-27, пакет `imports`);
   upsert-сервисы и эндпоинты preview/применение с отчётами (`ImportController`, §11.4) —
   2026-11-04; фильтр по отчётному периоду и события `IMPORT` — 2026-11-08; пересчёт категорий —
   2026-11-19; батчевая запись — 2026-11-21. Осталось: скачиваемый файл проблемных строк,
   идемпотентность (п. 51 §10).
4. **Пул и статистика** — ⚠️ частично: единый закреплённый список на обзвон готов (`V11` +
   `call_list_items`, `POST /worklist/preview`, `POST /worklist/generate` с переводом в `IN_POOL`,
   `GET /worklist/call-list`, 2026-11-19). Остаток шага: `GET /worklist/available` (свободные
   клиенты пула), `GET /stats/summary` (счётчики по категориям динамики; п. 41 §10 закрыт
   2026-12-07 — kcr-ml агрегирует их сам из `GET /clients/overview`, эндпоинт нужен только
   бэкенду/фронтенду; 2026-12-08: реализовано иначе — счётчики отдаёт нативный
   `GET /api/v1/analytics/summary`, `/stats/summary` как таковой не заведён), долговые колонки
   и фильтры ТЗ в `GET /clients`; фильтры и аудит самого списка — п. 52 §10.
5. **Претензии и санкции** — ✅ готово (`V10` + API, 2026-11-08, вместе с п. 1).
6. **ИИ-помощник** — ✅ готово вне этого бэкенда (сервис `ml/`, PR #9, 2026-11-08): чат, сводка,
   приоритизация; read-only гарантирован архитектурой kcr-ml. Правила динамики
   согласованы 2026-12-03 — kcr-ml берёт категорию из `SnapshotResponse` (§4); с 2026-12-06
   приоритизация клиентов не сканирует — только извлекает критерии `WorklistFilterRequest` (§9);
   с 2026-12-07 аналитика и экспорт читали весь справочник и срезы одним `GET /clients/overview`
   — ограничение в 500 клиентов снято, признак усечения не нужен (п. 41 §10 закрыт);
   2026-12-08 аналитика и экспорт — уже нативные эндпоинты бэкенда `GET /api/v1/analytics/*`
   и `POST /api/v1/analytics/export/xlsx` (домен `analytics/`, §3/§11.4), из kcr-ml удалены,
   `/clients/overview` удалён вместе с ними.

Тесты — по ходу каждого пункта (юнит сервисов, интеграционные сценарии; `@DataJpaTest` и
Testcontainers — п. 18 §10). Каждый пункт — отдельная ветка/PR в `develop` (конвенция
`feature/auth`); закрываемые пункты §11 переносятся в §3/§4/§9 в том же PR. Перед пушем и
слиянием — полный `./gradlew build`: к чему приводит прогон одних юнит-тестов, показывает п. 38 §10.

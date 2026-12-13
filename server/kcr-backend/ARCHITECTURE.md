# ARCHITECTURE — kcr-backend (краткая выжимка)

То, что нужно знать почти в каждой задаче. Разделы сжимают одноимённые разделы
[ARCHITECTURE-FULL.md](./ARCHITECTURE-FULL.md) под теми же номерами §1–§8 — подробности и
обоснования там; история работ (§9), открытые пункты (§10) и разбор ТЗ (§11) лежат только в
полном файле. Правила оформления кода — [AGENTS.md](./AGENTS.md) §2, здесь не повторяются.
Изменение архитектуры, стека, доменной модели или состояния проекта отражай в обоих файлах
в том же изменении.

## 1. Назначение проекта

**kcr-originals-tracker** — монорепозиторий сервиса контроля передачи оригиналов документов и
коммуникации с клиентами КЦР (KCR Originals Tracker).

- `server/kcr-backend` — REST-бэкенд на Spring Boot, единственный владелец данных (PostgreSQL):
  аутентификация (JWT, роли `ADMIN`/`OPERATOR`), пользователи, справочник клиентов (код KCR —
  естественный уникальный ключ) и Excel-импорт, срезы состояния передачи документов и 7 категорий
  динамики, операторский цикл (этапы, ответственный, единая история, претензии и санкции), рабочие
  списки («сегодня нужно», список на обзвон).
- `client/kcr-frontend` — SPA на React (Vite, JavaScript).
- `ml/` (kcr-ml) — сервис ИИ-помощника (Python/FastAPI): строго read-only, читает данные этого
  бэкенда через его REST API от имени пользователя. Аналитика и xlsx-экспорт — нативные
  эндпоинты бэкенда (домен `analytics/`, 2026-12-08), в kcr-ml остались только чат, brief,
  prioritize и заполнение писем.

Маршрут трафика: браузер → nginx образа фронтенда (один origin) → **весь** `/api/v1/**` в бэкенд.
Аутентификацию, роль и права проверяет только бэкенд: `/api/v1/ai/**` (домен `ai/`) он проксирует
в kcr-ml, WebSocket чата — relay. kcr-ml наружу не опубликован, отвечает только бэкенду по
внутреннему сервисному токену и сам ходит в бэкенд только GET-запросами с токеном пользователя.

Инструменты чата kcr-ml (2026-12-06, tool-calling): `build_client_brief` — краткая история
клиента перед звонком, `find_taken_in_work(from, to)`, `find_open_claims(statuses)`,
`find_untransferred_documents(min_percent)`; строго read-only — поверх GET-эндпоинтов бэкенда
(новые `taken-in-work`/`claims` — §3).

## 2. Технологический стек

| Компонент | Технология (версия) |
|---|---|
| Язык, сборка | Java 17; Gradle 9.7.1 (wrapper, Kotlin DSL) |
| Каркас | Spring Boot 4.1.1: MVC, Spring Data JPA (Hibernate), Spring Security (stateless), Bean Validation, WebSocket |
| БД, миграции | PostgreSQL 16; Flyway (модуль `spring-boot-flyway`) |
| JWT | jjwt 0.12.6 — только выдача access-токенов; проверка — resource server Spring Security |
| Прочее | Bucket4j 8.21.0 + Caffeine (rate limiting), Jackson 3 (`tools.jackson.*` — в Boot 4 вместо `com.fasterxml.jackson`), Lombok, Apache POI 5.5.1 (Excel: .xlsx — потоково (SAX/XSSFReader), .xls — usermodel) |
| Тесты | JUnit 5 (starter'ы `webmvc-test`, `data-jpa-test`, `security-test`); заглушка kcr-ml — MockWebServer |
| Контейнер | Docker, multi-stage Dockerfile (temurin 17, non-root) |

Группа `ru.quard0r`, корневой пакет — `ru.quard0r.kcrbackend`.

## 3. Структура пакетов (package-by-feature)

Контроллер и сервисы лежат в корне пакета домена, `model/`, `repository/`, `dto/` — его подпакеты.

| Пакет | За что отвечает |
|---|---|
| `ai/` | `/api/v1/ai/**`: прокси к kcr-ml — чат (ticket + relay WebSocket), brief, prioritize (аналитика и export/xlsx удалены из прокси 2026-12-08 — домен `analytics/`), одноразовые ticket'ы |
| `analytics/` | `/api/v1/analytics/**` (2026-12-08, нативная замена ml-аналитики): `GET summary`/`dynamics`/`top-debt`/`operators` (`AnalyticsController`, обе роли); `POST export/xlsx` (`AnalyticsExportController`, только ADMIN, тело `{kind, title?, table?}`, ответ — xlsx-байты); агрегации считает Java (`AnalyticsService`), xlsx пишет Apache POI (`XlsxWriter`) |
| `auth/` | `/api/v1/auth/**`: вход, ротация refresh-токенов, блокировка аккаунта, очистка токенов (самостоятельной регистрации нет с 2026-12-06 — аккаунты заводит администратор) |
| `clients/` | `/api/v1/clients/**`, `/api/v1/worklist/**` (today, preview/generate по `WorklistFilterRequest`, call-list), `release-by-user` — массовое снятие ответственного (админ), смена этапа по ролям (`StagePolicy`), `BusinessDateService.today()` — «сегодня» по бизнес-зоне (§7); `events/` — история, претензии, санкции (сущности и репозитории лежат прямо в пакете, без `model/` и `repository/`) |
| `snapshots/` | срезы и расчёт категорий динамики (`DynamicsService`) |
| `imports/` | Excel-импорт через сессии загрузок: парсеры-адаптеры → командные DTO, staging-строки сессии, применение по id сессии |
| `users/` | пользователи: справочник и создание учётных записей (`POST /users`, админ), bootstrap администратора (`AdminBootstrap`) |
| `common/` | `error/` (контракт ошибок), `validation/` (`@Inn`/`@Kpp`/`@KcrCode` — единые правила формата для DTO и парсеров), нормализаторы, `PageLimits` + `PageResponse` |
| `security/` | JWT-инфраструктура, `AuthRateLimiter` |
| `config/` | бины Spring: `SecurityConfig`, `JpaAuditingConfig` |

Направление зависимостей между доменами (по фактическому импорту):

```
ai        → security, common
analytics → clients, snapshots, users, common   (2026-12-08: категории/percent — snapshots,
            операторы и клиенты — clients/users)
auth      → users, security, common
security  → users, common
clients   → snapshots, users, common      (clients.events → clients — тот же домен)
snapshots → clients.model                 (Client: FK, workStartDate/createdAt — правило «новичка»)
imports   → clients (+ clients.events, включая репозитории — ради батчевой записи),
            snapshots, users.model, common
config    → security, ai                  (регистрация WebSocket-хендлера чата)
```

- `common` не импортирует ничего из доменных пакетов. Контроллер не обращается к репозиториям и
  не содержит бизнес-логики; сервис не знает о HTTP; репозитории работают только с сущностями.
- Исключения: `clients ↔ snapshots` — цикл на уровне пакетов (п. 62 §10 ARCHITECTURE-FULL.md);
  `imports` пишет в историю напрямую через `ClientEventRepository` (события пакетом, `saveAll`),
  а не через `ClientEventService.record`.

2026-12-06 — в структуре появился ещё один домен, `emails/` (дополнение к таблице выше): письма
клиентам из карточки клиента — `EmailController` (`GET /api/v1/email-templates`, `POST|GET
/api/v1/clients/{id}/emails/drafts`, `POST …/emails/drafts/{draftId}/send`), `EmailService`,
`EmailAccessPolicy` (право «админ или ответственный клиента»), `LetterIntegrityValidator`,
`MailConfig` + `MailSendingService` (SMTP-отправка); `model/`, `repository/`,
`dto/` — по общей схеме. Подробности — §3, §4, §6, §7 ARCHITECTURE-FULL.md.

2026-12-07 — составление письма без ручного ввода фактов: адресат письма (`contactFullName`) —
«Имя Отчество» менеджера, разбирается из поля `clients.manager` (пустой — разбор `contactPerson`,
оба пусты — «коллега»), `period` — отчётный период последнего среза клиента (срезов нет —
`EMAIL_EXTRA_REQUIRED`), ссылки/адреса (`doxiUrl`/`instructionUrl`/`courierAddress`/
`postAddress`) подставляет kcr-ml из своего окружения; `GET /api/v1/email-templates` отдаёт
только шаблоны, единственное ручное поле — `deadline` CALL_SUMMARY. Подробности — §4, §7
ARCHITECTURE-FULL.md.

2026-12-06 — read-only дополнения для вопросов ИИ-помощника: `GET /api/v1/clients/taken-in-work`
(клиенты, взятые в работу в диапазоне дат; факт восстанавливается по событиям `ASSIGNEE_CHANGED`
«Взят в работу: …», отдельного поля нет; `limit` — по умолчанию 200, максимум 500),
кросс-клиентский `GET /api/v1/claims?status` (выборка из
`NEW`/`SENT`/`RECEIVED`/`SATISFIED`/`CANCELLED`, «незакрытые» = первые три) и необязательный
Boolean `hadUntransferredDocuments` в `WorklistFilterRequest` («у клиента был срез с долгом»;
вместе с `minUntransferredPercent` — «были неотправленные документы и сейчас >10%»). Без
миграций, `@PreAuthorize` как у соседних; подробности — §11.4 ARCHITECTURE-FULL.md.

2026-12-06 — единый обзор справочника для ml-аналитики: `GET /api/v1/clients/overview`
(`ClientAnalyticsController`, `ClientAnalyticsService`, DTO `ClientsOverviewResponse` в
`clients/dto/`) — весь справочник одним ответом без пагинации и капов: `clients` — те же
элементы `ClientResponse`, что выдаёт `GET /api/v1/clients`, `snapshots` — плоский список
`SnapshotResponse` (с `clientId`) всех срезов этих клиентов, выборка по `client_id IN (…)`
партиями по 1000 id. С 2026-12-07 область видимости — как у `GET /api/v1/clients`: весь
справочник любому аутентифицированному пользователю, без фильтрации по роли на обоих
эндпоинтах (оператор видит ровно то же, что админ — отдельной области «только свои» нет).
Это единственный источник справочника для аналитики и экспорта kcr-ml: кап 500 клиентов снят,
постраничный fan-out `GET /clients` (≤100/страница) + `GET /snapshots` (≤500 id/запрос) ml
больше не использует (п. 41 §10 ARCHITECTURE-FULL.md закрыт). Read-only, без миграций,
доступ — стандартный JWT; подробности — §11.4 ARCHITECTURE-FULL.md.
(эндпоинт удалён 2026-12-08: аналитика перенесена на нативные эндпоинты бэкенда — домен
`analytics/`, потребители исчезли).

2026-12-14 — долговые фильтры списка на обзвон считает БД (`clients/DebtFilters` —
`Specification` с коррелированным `EXISTS` последнего среза; сохранённой `dynamics_category`
доверяем, срез с NULL-категорией категорийным фильтром не проходит); `GET /worklist/call-list`
пагинирован (page/size, дефолт 0/20, максимум `PageLimits.MAX_PAGE_SIZE` = 100, в ответе плоские
`page`/`size`/`totalElements`/`totalPages` рядом с прежними полями); лента событий приняла
необязательный `?type=` (значения enum `ClientEventType`); .xlsx импорта читается потоково
(SAX/XSSFReader, .xls — usermodel). Подробности — §9, §10 ARCHITECTURE-FULL.md.

## 4. Доменная модель

Таблицы полей и ограничений — §4 ARCHITECTURE-FULL.md; все таблицы созданы миграциями `V1`–`V17`.
Связи — `@ManyToOne LAZY`: к `User` — `RefreshToken`, `Client.assignee`, `ClientEvent.author`,
`CallListItem.createdBy`, авторы `ImportSession` (`createdBy`/`appliedBy`/`rejectedBy`); к `Client` —
`DocumentTransferSnapshot`, `ClientEvent`, `Claim`, `CallListItem` (уникален: клиент в списке не
более одного раза), связь «клиент–тип» (`client_client_types`, `V17`); к `Claim` — `Sanction`; к
`ImportSession` — `ImportRow`, `ImportSessionFile` (1:1), `ImportSession.duplicateSession` (на неё же).

| Сущность (таблица) | Главные инварианты |
|---|---|
| `User` (`users`) | `username`/`email` — в нижнем регистре, уникальны регистронезависимо (unique-индексы по `lower(...)`); `displayName` — публичное имя (varchar(100), `V16`; JWT-claim `display_name`), вход — по username; самостоятельной регистрации нет — учётные записи заводит администратор (`POST /users`, роль по умолчанию `OPERATOR`, 2026-12-06) |
| `RefreshToken` (`refresh_tokens`) | в БД только SHA-256-хеш сырого UUID; `rotatedDate = null` — активный токен, значение — ротирован |
| `Client` (`clients`) | код KCR — естественный уникальный ключ (канонический вид `^[A-Z]{3}\d{5}$`, верхний регистр); обязательны код KCR, ИНН, название организации; `null` = данных нет (для булевых `null` ≠ `false`); `stage` — этап работы, отдельно от состояния документов; `assignee = null` — не взят в работу; типы клиента — множество в `client_client_types` (`V17`, любая комбинация VIP / TECH_PARTNER / WORKS_VIA_MP / NEWCOMER; одиночная колонка `client_type` удалена, значения перенесены), `NEWCOMER` добавляется и автоматически — дата начала работы менее 6 месяцев назад (авто-новичок в БД не хранится, вычисляется; отображается один раз); `workStartDate` (`V17`) — «Дата начала работы»: заполняется Excel-импортом, правит только админ (оператору — просмотр, попытка изменить — 403), стереть через API нельзя (отсутствие поля = не менять); в DTO — `clientTypes` (набор), `workStartDate`, вычисляемый `isNewcomer`; фильтр реестра по типам — по эффективному набору (ручные ∪ авто-новичок); `createdAt` — фолбэк базы правила «новичок» (основная база — `workStartDate`), по факту момент загрузки строки в БД (п. 40 и 68 §10 ARCHITECTURE-FULL.md) |
| `DocumentTransferSnapshot` (`document_transfer_snapshots`) | только добавляются, никогда не перезаписываются; уникальности (клиент, период, дата) нет; доля непереданных в БД не хранится, считается при выдаче; `dynamicsCategory` и `previousNotTransferred` заполняются при импорте — история затронутого клиента сортируется по дате и пересчитывается целиком; списки пересчитывают категорию по текущей истории (исключение с 2026-12-14: долговые фильтры списка на обзвон идут в БД по сохранённой `dynamics_category` — `DebtFilters`) |
| `CallListItem` (`call_list_items`) | единый список на обзвон: один для всех операторов, изменяет и пересоставляет только администратор |
| `ClientEvent` (`client_events`) | единая история: любая мутация оставляет запись с автором и временем, выдача от новых к старым; поля звонка разрешены только `CALL`, результат звонка для `CALL` обязателен |
| `Claim` (`claims`), `Sanction` (`sanctions`) | добавляет и меняет только администратор; `number` претензии иммутабелен; название санкции — свободный текст; каждая мутация дублируется событием `CLAIM`/`SANCTION` |
| `ImportSession` (`import_session`) | загрузка Excel как единица работы: статус `PREVIEWED` → `APPLIED`/`REJECTED`; имя/размер/SHA-256 файла, дата среза и период, skipped-листы, счётчики по действиям; файл — отдельно в `import_session_file` (bytea, 1:1, удаляется вместе с сессией); `duplicate_session_id` зарезервирован до стадии 2; подтверждает любой админ — автор событий `IMPORT` |
| `ImportRow` (`import_row`) | staging-журнал сессии: одна строка на команду или ошибку разбора; `action` — `CREATE`/`UPDATE`/`UNCHANGED`/`UNMATCHED`/`ISSUE`/`SKIPPED` (`UNCHANGED` — стадия 3); `payload` — команда как JSON (jsonb), у `ISSUE` — обёртка `{command, problemFields}`: частичная команда (отбракованные поля `null`) и сырые значения отбракованных полей из файла; строки применённой сессии остаются как журнал и автоматически не удаляются; проблемную строку
(`ISSUE`/`SKIPPED`/`UNMATCHED`) можно исправить из предпросмотра, пока сессия `PREVIEWED`
(`PUT …/rows/{rowId}/client|snapshot`). Форма правки подставляет в отбракованные поля значение
из файла (поле `problemFields` в ответе строк) и выделяет эти поля; сохранение правки снимает
остальные `ISSUE`-записи той же строки файла; выделение и подсказка снимаются, когда значение
поля становится корректным. |

Enum'ы в БД — `@Enumerated(EnumType.STRING)` (varchar + CHECK-список); расширение справочника —
новая миграция с заменой CHECK. Значения остальных справочников — §4 ARCHITECTURE-FULL.md.

- `WorkStage`: `NOT_IN_WORK → IN_POOL → FIRST_CALL → WAITING_CLIENT_DEADLINE → RECHECK →
  SECOND_CALL → CLAIM_WORK → COMPLETED`. Порядок переходов не контролируется; тот же этап —
  no-op без события; взятие клиента (`take` — любой клиент без ответственного на любом этапе)
  при текущем этапе `NOT_IN_WORK`/`IN_POOL` ставит `FIRST_CALL`, рабочий этап сохраняется;
  всегда пишется «Взят в работу», `STAGE_CHANGED` — только при фактической смене этапа. Права
  (`clients/StagePolicy`): админ — любой этап, оператор — рабочие этапы
  (кроме `NOT_IN_WORK`/`IN_POOL`) своих клиентов.
- `DynamicsCategory`: `NO_DEBT`, `FIRST_OCCURRENCE`, `DECREASING`, `UNCHANGED_OR_GROWING`,
  `REAPPEARED`, `PERSISTENT`, `NEWCOMER_RISK`. Считает `snapshots/DynamicsService`
  при импорте (категория сохраняется в строку среза) и на лету в списках; «предыдущий» —
  последний срез того же отчётного периода (точное правило — §4 ARCHITECTURE-FULL.md, 2026-12-03);
  «новичок» — менее 6 месяцев между датой среза и `clients.work_start_date` («Дата начала
  работы»; её нет — `clients.created_at`, появление в сервисе); ровно 6 месяцев — уже не
  новичок, срез с датой раньше базы «новичком» не считается.
- `ClientEventType`: `CALL`, `LETTER_SENT`, `COMMENT` — вручную через `POST /clients/{id}/events`
  (системный тип вручную отклоняется — `EVENT_TYPE_NOT_ALLOWED`); `STAGE_CHANGED`,
  `ASSIGNEE_CHANGED`, `IMPORT`, `CLAIM`, `SANCTION` — только сервисным слоем
  (`ClientEventService.record`). `CALL` может сменить этап (отдельное событие `STAGE_CHANGED` в
  той же транзакции) и задаёт `clients.next_contact_at`.

Первичные ключи — суррогатные `id`: у `clients`, `client_events`, `document_transfer_snapshots`,
`import_row` единственный генератор — sequence с шагом 50 (`allocationSize = 50`, батчинг INSERT;
`V12`, `V13`, `V14`), в том числе для вставок мимо Hibernate; остальные таблицы — `IDENTITY`.

Письма клиентам (2026-12-06, миграция `V15__email_letters.sql`, поля и ограничения — §4
ARCHITECTURE-FULL.md): `EmailTemplate` (`email_templates`) — справочник шаблонов с
`{{плейсхолдерами}}`, `code` уникален, сид — три дословных шаблона (`CALL_MISSED`, `CALL_SUMMARY`,
`MEETING_AGENDA`); `EmailDraft` (`email_drafts`) — черновик письма: клиент, код шаблона, получатель,
заполненные тема/текст, статус `PENDING`/`SENT`, автор, время, `sentAt`. Право составить/отправить
письмо по клиенту — админ или его ответственный (`emails/EmailAccessPolicy`, иначе 403
`EMAIL_ACCESS_FORBIDDEN`). Заполненное ИИ письмо перед сохранением проверяет
`emails/LetterIntegrityValidator` — в тексте остались все сегменты шаблона и не осталось `{{`,
иначе 502 `LETTER_FILL_INVALID`. Факты собирает бэкенд сам (2026-12-07): `contactFullName` —
«Имя Отчество» из `clients.manager`, `period` — отчётный период последнего среза клиента
(правило разбора и фолбэки — §4 ARCHITECTURE-FULL.md); единственное ручное поле — `deadline`
CALL_SUMMARY; ссылки/адреса бэкенд не отправляет — их подставляет kcr-ml из своего окружения
(§7 ARCHITECTURE-FULL.md).

## 5. Аутентификация (JWT)

Схема stateless: без сессий, CSRF отключён, серверного блок-листа access-токенов нет.

- **Токены и пароли.** Access — HS256 (ключ `jwt.secret`), subject = id пользователя, claims
  `preferred_username`, `display_name` (публичное имя, 2026-12-06; у старых токенов — клиентский
  fallback на `preferred_username`), `email`, `roles`, `jti`, срок — `jwt.access-expiration` (15 мин); refresh
  — срок `jwt.refresh-expiration` (7 дней). Пароли — только хеш `DelegatingPasswordEncoder`
  (`{bcrypt}$2a$…`; хеши без префикса матчатся fallback-BCrypt).
- **Проверка access-токена** — resource server: `NimbusJwtDecoder` →
  `security/JwtAuthenticationConverter` (subject → id, пользователь — через Caffeine-кэш с TTL
  30 с) → `UserAuthenticationToken` с principal `CustomUserDetails`. Любая неудача (испорченный,
  истёкший токен, неизвестный пользователь) — 401, не 500.
- **Имперсонация для вызовов ml (2026-12-08).** Запрос с заголовками `X-Internal-Token`
  (`app.ml.internal-token`, сверка constant-time через `MessageDigest.isEqual`) и
  `X-Kcr-User-Id` аутентифицируется как пользователь с этим id из БД — роль тоже берётся из БД,
  заголовок роли не доверяем. `security/InternalTokenImpersonationFilter` стоит в цепочке перед
  `BearerTokenAuthenticationFilter` и кладёт в `SecurityContext` тот же `UserAuthenticationToken`
  с principal `CustomUserDetails`, что и JWT-конвертер; неверный токен, нечисловой или
  неизвестный id — 401 (`RestAuthenticationEntryPoint`). Без обоих заголовков фильтр прозрачен —
  JWT-цепочка работает как раньше (одиночный заголовок из пары тоже не имперсонирует). Нужно,
  чтобы tool-вызовы ml к бэкенду не падали по 401 в долгих диалогах: раньше они шли под JWT
  пользователя, замороженным на открытии WS, который живёт 15 минут.
- **`login`** — любая `AuthenticationException` → единый 401 «Invalid credentials», в том числе
  при блокировке аккаунта.
- **`refresh`** — `RefreshTokenService.rotate(rawToken)` в одной транзакции под `SELECT … FOR
  UPDATE` (только строка `refresh_tokens`, без JOIN FETCH): конкурентные запросы с одним токеном
  сериализуются. Повторное предъявление ротированного токена (reuse-detection) — отзыв **всех**
  refresh-токенов пользователя и 401; неизвестный и просроченный — 401. `AuthService.refresh`
  намеренно без `@Transactional`: иначе откат по 401 отменил бы уже сделанный отзыв.
- **`logout`** — требует access-токен, отзывает все refresh-токены пользователя (все устройства),
  204; access-токен валиден до истечения срока.
- **Антибрутфорс** — rate limiting `POST /api/v1/auth/login` (Bucket4j, ключ — пара
  username+IP, `security/AuthRateLimiter`; переполнение → 429 `TOO_MANY_AUTH_ATTEMPTS`; состояние
  in-memory, локально для инстанса) и блокировка аккаунта (`users.failed_attempts`/`locked_until`:
  5 неудач → блок на 15 минут; счётчик — атомарный bulk-UPDATE в отдельной транзакции
  `REQUIRES_NEW`, успех сбрасывает).
- **Маршруты и ответы.** Публичны `/api/v1/auth/**` (кроме `/api/v1/auth/logout`) и служебный
  `/error`, всё остальное — только аутентифицированным; самостоятельной регистрации нет
  (`register` удалён 2026-12-06) — учётные записи заводит администратор
  (`POST /users`, роль по умолчанию `OPERATOR`). Права — `@PreAuthorize("hasRole('…')")`. 401 — всегда с телом `ErrorResponse` и
  заголовком `WWW-Authenticate: Bearer` (`RestAuthenticationEntryPoint`, причина только в
  debug-лог); 403 от `@PreAuthorize` и из filter chain — единый контракт `ACCESS_DENIED`
  (`RestAccessDeniedHandler`, §6).
- **Администратор.** Если в БД нет ни одного `ADMIN`, старт создаёт его из
  `ADMIN_USERNAME`/`ADMIN_PASSWORD` (`AdminBootstrap`: в prod без них — fail-fast).
- **kcr-ml за бэкендом.** Домен `ai/` после проверки токена и прав добавляет внутренний
  сервисный токен (`app.ml.internal-token`, ≥ 32 байта, иначе приложение не стартует) и заголовки
  `X-Kcr-User-Id`/`X-Kcr-User-Role`, токен пользователя передаёт как есть — права на данные
  снова считает бэкенд. Проксируются только чат, brief и prioritize; аналитические GET-маршруты
  и `export/xlsx` удалены из прокси 2026-12-08 — аналитика теперь нативные эндпоинты бэкенда
  `GET /api/v1/analytics/{summary,dynamics,top-debt,operators}` (обе роли), а xlsx-экспорт —
  бэкендовый ADMIN-эндпоинт `POST /api/v1/analytics/export/xlsx` (домен `analytics/`, §3).
  `prioritize` — только `ADMIN`. Приоритизация только
  извлекает критерии: запрос `{prompt}` (1–2000 символов), ответ `{criteria}` — подмножество
  полей `WorklistFilterRequest`; фронтенд отправляет его телом `POST /worklist/preview`, затем
  `POST /worklist/generate` (режим «По описанию» списка на обзвон) — отбор идёт общим с
  фильтрами конвейером по всей базе (состав полей — §11.4 ARCHITECTURE-FULL.md). WebSocket чата
  (`/api/v1/ai/chat`) открывается по одноразовому ticket'у (`POST /api/v1/ai/chat/ticket`,
  привязан к access-токену; повторный или чужой — 401 до upgrade). kcr-ml недоступен или отверг
  внутренний токен — 503 `AI_SERVICE_UNAVAILABLE`, не 401. Сессии диалога (2026-12-08) отвязаны
  от соединения: kcr-ml держит их в реестре по паре (user_id, conversation_id) — чат переживает
  переподключение WS и смену вкладки, неактивная сессия выселяется по TTL 120 минут (потолок
  200 сессий); историю и `conversation_id` держит фронтенд в localStorage (кнопка «Новый чат»
  начинает новый диалог), перезапуск ml активные диалоги теряет. Подробности — §5, §9
  ARCHITECTURE-FULL.md.

## 6. Исключения и контракт ошибок

- Сервисы бросают единственное исключение `DomainException(ErrorCode)` (`common/error/`);
  новое поведение ошибки — новая константа `ErrorCode` («код, HTTP-статус, сообщение по
  умолчанию»), а не новый класс.
- Маппинг в HTTP — только `GlobalExceptionHandler`. Единый формат `ErrorResponse`:
  `{ "code", "message", "timestamp" }`, `timestamp` — ISO-8601, не epoch-millis.
  Неаутентифицированным тот же контракт отдаёт `RestAuthenticationEntryPoint` (401
  `AUTHENTICATION_REQUIRED`).
- `DataIntegrityViolationException` (гонка «exists-проверка + save») различается по имени
  нарушенного констрейнта/индекса: уникальность username, email и кода KCR → точный код 409
  (`USERNAME_ALREADY_TAKEN`, `EMAIL_ALREADY_TAKEN`, `CLIENT_ALREADY_EXISTS`), прочее →
  `DATA_CONFLICT`.
- Непредвиденное — catch-all `INTERNAL_ERROR` (500): причина только в логе, ответ нейтрален.

Коды по статусам: 401 — `AUTHENTICATION_REQUIRED`, `INVALID_CREDENTIALS`, `INVALID_REFRESH_TOKEN`;
403 — `STAGE_CHANGE_FORBIDDEN`, `ACCESS_DENIED`; 404 — `CLIENT_NOT_FOUND`, `USER_NOT_FOUND`,
`CLAIM_NOT_FOUND`, `SANCTION_NOT_FOUND`, `IMPORT_SESSION_NOT_FOUND`, `IMPORT_ROW_NOT_FOUND`,
`RESOURCE_NOT_FOUND`;
405 — `METHOD_NOT_ALLOWED`; 409 — `CLIENT_ALREADY_TAKEN`, `DATA_CONFLICT`,
коды уникальности из пункта выше и `IMPORT_SESSION_ALREADY_APPLIED`, `IMPORT_SESSION_REJECTED`,
`IMPORT_SESSION_STALE`, `IMPORT_ROW_NOT_EDITABLE`, `IMPORT_ROW_KCR_CODE_DUPLICATE`; 415 —
`UNSUPPORTED_MEDIA_TYPE`; 429 — `TOO_MANY_AUTH_ATTEMPTS`; 503 — `AI_SERVICE_UNAVAILABLE`; 500 —
`INTERNAL_ERROR`, `SHA256_UNAVAILABLE`; остальные — 400 (валидация `VALIDATION_FAILED`, разбор
запроса, правила домена, счётчики строки импорта `IMPORT_ROW_COUNTS_INVALID`). Полный реестр
с источниками —
§6 ARCHITECTURE-FULL.md.

Прежние пробелы контракта (403 с пустым телом, 500 `INTERNAL_ERROR` вместо 405/415/400) закрыты
2026-12-03: отказ `@PreAuthorize` и filter chain — 403 `ACCESS_DENIED`; неподдерживаемый метод —
405 `METHOD_NOT_ALLOWED`; неподдерживаемый `Content-Type` и не-multipart-тело в multipart-эндпоинте
(без `IOException` в цепочке причин) — 415 `UNSUPPORTED_MEDIA_TYPE`; multipart-запрос импорта без
части `file` — 400 `IMPORT_FILE_REQUIRED`.

Ошибки правки строки сессии (2026-12-04): строки нет в этой сессии — 404 `IMPORT_ROW_NOT_FOUND`;
строка не из редактируемого набора (`ISSUE`/`SKIPPED`/`UNMATCHED`) либо тип эндпоинта не совпал
с типом сессии — 409 `IMPORT_ROW_NOT_EDITABLE`; код KCR уже у другой строки той же сессии — 409
`IMPORT_ROW_KCR_CODE_DUPLICATE`; «непереданных» больше, чем «всего», — 400
`IMPORT_ROW_COUNTS_INVALID`; нарушение формата полей — 400 `VALIDATION_FAILED`; применённая или
отозванная сессия даёт те же 409, что и применение (`IMPORT_SESSION_ALREADY_APPLIED` /
`IMPORT_SESSION_REJECTED`).

Коды писем (2026-12-06, домен `emails/`): 403 — `EMAIL_ACCESS_FORBIDDEN`; 404 —
`EMAIL_TEMPLATE_NOT_FOUND`, `EMAIL_DRAFT_NOT_FOUND` (черновик не существует или принадлежит другому
клиенту); 400 — `EMAIL_RECIPIENT_INVALID`, `EMAIL_EXTRA_REQUIRED` (пустой `deadline` CALL_SUMMARY
либо у клиента нет срезов — отчётный период взять неоткуда); 409 — `EMAIL_DRAFT_ALREADY_SENT`;
503 — `MAIL_NOT_CONFIGURED` (SMTP выключен, `app.mail.enabled=false`); 502 — `LETTER_FILL_INVALID`.
Недоступный kcr-ml при составлении отвечает существующим 503 `AI_SERVICE_UNAVAILABLE`. Полный
реестр с источниками — §6 ARCHITECTURE-FULL.md.

## 7. Конфигурация

`src/main/resources/application.yaml` — общая часть; профили `dev` и `prod`
(`application-dev.yaml`, `application-prod.yaml`); без явного профиля (`bootRun`, тесты) активен `dev`.

- Общая часть: `spring.jpa.hibernate.ddl-auto=validate`, OSIV выключен, батчинг
  (`hibernate.jdbc.batch_size=50`, `order_inserts`, `order_updates`), лимиты multipart (10 МБ / 15 МБ).
- `dev`: БД compose-стенда `jdbc:postgresql://localhost:5433/kcr` (пользователь `kcr`), CORS
  `http://localhost:5173`, подключает `.env`. `prod`: подключение к БД и `JWT_SECRET` строго из
  окружения, без значений по умолчанию — незаданные переменные не дают приложению стартовать.

| Переменная | Профили | Назначение |
|---|---|---|
| `DB_PASSWORD`, `JWT_SECRET`, `ML_INTERNAL_TOKEN` | dev, prod | пароль БД; HMAC-ключ JWT (≥ 32 байта); внутренний токен для kcr-ml (≥ 32 байта, в kcr-ml — `AUTH_INTERNAL_TOKEN`) |
| `DB_URL`, `DB_USERNAME`, `ADMIN_USERNAME`, `ADMIN_PASSWORD`, `ML_BASE_URL` | prod; в dev опциональны | подключение к БД; первый администратор; адрес kcr-ml |
| `APP_CORS_ALLOWED_ORIGINS` | опциональна | CORS-origins через запятую; пустой список — кросс-доменные запросы не разрешены |

- Секреты в репозитории не хранятся. Локально — `server/kcr-backend/.env` (копия шаблона
  `.env.example`, в `.gitignore`), его подключает профиль `dev`, переменные окружения
  приоритетнее. Для контейнерного стенда те же значения задаёт **корневой** `.env` (шаблон —
  корневой `.env.example`); в контейнере `SPRING_PROFILES_ACTIVE=prod`, часовой пояс UTC.
- Прикладные свойства: `app.cleanup.refresh-token-cron` (`0 0 4 * * *`);
  `app.admin.username`/`app.admin.password`; антибрутфорс —
  `app.security.auth-rate-limit.capacity` (10) с `refill-duration` (1m) и
  `app.security.account-lockout.max-failed-attempts` (5) с `lock-duration` (15m); kcr-ml —
  `app.ml.base-url`, `app.ml.internal-token`; бизнес-зона расчётов «сегодня» —
  `app.business-zone` (env `BUSINESS_ZONE`, по умолчанию `Europe/Moscow`, 2026-12-03);
  «сегодня» считает `clients/BusinessDateService.today()` — единственное место расчёта.
- Схема БД — Flyway: миграции `V1`–`V17` в `src/main/resources/db/migration` применяются при
  старте до инициализации JPA (перечень — §7 ARCHITECTURE-FULL.md). Применённые файлы не
  редактируются — любое изменение схемы в новую `V<n>__*.sql`. `V17` (2026-12-08) — типы клиента
  (`client_client_types` вместо одиночной `clients.client_type`, значения перенесены) и
  `clients.work_start_date` «Дата начала работы».
- Задача Gradle `test` без переменной окружения подставляет заглушку `ML_INTERNAL_TOKEN` —
  `./gradlew build` не требует локального секрета.
- SMTP писем (2026-12-06): `app.mail.enabled` (env `MAIL_ENABLED`, по умолчанию `false`) — при
  `false` бин `JavaMailSender` не создаётся и отправка отвечает 503 `MAIL_NOT_CONFIGURED`;
  `app.mail.host`/`port`/`username`/`password`/`from` (env `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`,
  `SMTP_PASSWORD`, `MAIL_FROM`). Префиллов у бэкенда больше нет (2026-12-07): `doxiUrl`/
  `instructionUrl`/`courierAddress`/`postAddress` подставляет kcr-ml из своих переменных
  `DOXI_URL`/`DOCS_INSTRUCTION_URL`/`COURIER_ADDRESS`/`POST_ADDRESS` (в compose — сервис `ml`).
  Схема данных писем —
  миграция `V15__email_letters.sql`: таблицы `email_templates` и `email_drafts`, сид трёх шаблонов
  (составление черновика, проверка целостности и коды ошибок — §4 и §6 ARCHITECTURE-FULL.md).

## 8. Сборка и запуск

Предусловия: JDK 17 (toolchain — Gradle сам не скачивает), запущенный контейнер `kcr-db-1`
(`docker start kcr-db-1` из корня репозитория; создаётся `docker compose up -d db`) и файл
`server/kcr-backend/.env` с секретами (шаблон — `.env.example`).

```bash
# из каталога server/kcr-backend
./gradlew build          # сборка + все тесты (нужен PostgreSQL)
./gradlew test           # только тесты
./gradlew bootRun        # http://localhost:8080 (профиль dev, БД localhost:5433)
./gradlew bootRun --args='--create-admin'   # одноразовый администратор, приложение завершается
```

- Отчёт о тестах — `build/reports/tests/test/index.html`.
- Интеграционные тесты идут в ту же базу `kcr-db-1` и применяют к ней миграции; юнит-тесты не
  ловят проблемы со схемой и посевом данных (п. 38 §10 ARCHITECTURE-FULL.md) — прогоняй и их.
  Упавшие посреди сценария тесты оставляют в dev-БД данные (п. 18 §10 ARCHITECTURE-FULL.md).
- `app` собирается из `Dockerfile` (multi-stage, non-root) с профилем `prod` и работает в UTC;
  тесты при сборке образа не запускаются. Образ иммутабелен: после переключения веток или мержа
  пересобери его (`docker compose up -d --build app`). Параметры JVM — `JAVA_OPTS` из корневого
  `.env` (compose передаёт переменную в контейнер; пусто — JVM сама выбирает размер кучи).

Контейнерный стенд (весь монорепо; из корня репозитория, настройки — корневой `.env`):

```bash
docker compose up -d --build     # db, app (:8080), ml (порт не публикуется), frontend (:5173)
docker compose logs -f app
docker compose down              # остановить; down -v — вместе с данными БД
```

## Карта полного документа

| Раздел [ARCHITECTURE-FULL.md](./ARCHITECTURE-FULL.md) | Когда открывать |
|---|---|
| §1 Назначение проекта | подробнее о фронтенде, kcr-ml, маршруте трафика |
| §2 Технологический стек | назначение и версия каждой зависимости |
| §3 Структура пакетов | полное дерево: какой класс где лежит |
| §4 Доменная модель | таблицы полей и индексов, алгоритм `classifySnapshot`, автокомментарии |
| §5 Аутентификация | обоснование решений, параметры антибрутфорса, ticket чата |
| §6 Исключения и контракт ошибок | полный реестр кодов с источниками |
| §7 Конфигурация | таблица переменных, миграции `V1`–`V16`, `.env` и compose |
| §8 Сборка и запуск | устройство `Dockerfile` |
| §9 Текущее состояние | что реализовано и состояние проверок («Сводка»); что, когда и почему сделано («Хронология работ») |
| §10 Требуемые изменения | открытые проблемы и целевые решения (пункты с постоянной нумерацией): перед правкой домена посмотри, нет ли пункта про него |
| §11 Требования из ТЗ и план домена | границы MVP, бизнес-правила, целевая модель, **полный список REST-эндпоинтов (11.4)**, открытые вопросы к заказчику, порядок внедрения |

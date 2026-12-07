"""Russian labels of domain enums shown to the user (item 55b).

The strings mirror kcr-frontend (``src/labels.js``: ``WORK_STAGES``,
``EVENT_TYPE_LABELS``, ``CALL_RESULTS``, ``CLAIM_STATUSES``,
``SANCTION_STATUSES``, ``DYNAMICS_CATEGORY_LABELS`` and ``Badges.jsx``:
``CLIENT_TYPE_LABELS``) verbatim, so the AI answers call the same dictionary
values the operators already see in the main interface. Enum names
("PERSISTENT", "FIRST_CALL") must never reach a user-facing reason.
"""

from __future__ import annotations

from collections.abc import Iterable

from kcr_ml.domain.model import (
    CallResult,
    ClaimStatus,
    ClientEventType,
    ClientType,
    DynamicsCategory,
    SanctionStatus,
    WorkStage,
)

STAGE_LABELS: dict[WorkStage, str] = {
    WorkStage.NOT_IN_WORK: "Не в работе",
    WorkStage.IN_POOL: "В общем пуле",
    WorkStage.FIRST_CALL: "Первый звонок",
    WorkStage.WAITING_CLIENT_DEADLINE: "Ожидание срока клиента",
    WorkStage.RECHECK: "Повторная проверка",
    WorkStage.SECOND_CALL: "Второй звонок",
    WorkStage.CLAIM_WORK: "Претензионная работа",
    WorkStage.COMPLETED: "Цикл завершён",
}

DYNAMICS_CATEGORY_LABELS: dict[DynamicsCategory, str] = {
    DynamicsCategory.NO_DEBT: "Всё передано",
    DynamicsCategory.FIRST_OCCURRENCE: "Впервые появились",
    DynamicsCategory.DECREASING: "Уменьшается",
    DynamicsCategory.UNCHANGED_OR_GROWING: "Не меняется / растёт",
    DynamicsCategory.REAPPEARED: "Вернулся после погашения",
    DynamicsCategory.PERSISTENT: "Сохраняется длительно",
    DynamicsCategory.NEWCOMER_RISK: "Долг у новичка",
}

CLIENT_TYPE_LABELS: dict[ClientType, str] = {
    ClientType.VIP: "VIP",
    ClientType.TECH_PARTNER: "Технологический партнёр",
    ClientType.WORKS_VIA_MP: "Работает через МП",
    ClientType.NEWCOMER: "Новичок",
}

CLIENT_EVENT_TYPE_LABELS: dict[ClientEventType, str] = {
    ClientEventType.CALL: "Звонок",
    ClientEventType.LETTER_SENT: "Письмо отправлено",
    ClientEventType.COMMENT: "Комментарий",
    ClientEventType.STAGE_CHANGED: "Смена этапа",
    ClientEventType.ASSIGNEE_CHANGED: "Ответственный",
    ClientEventType.IMPORT: "Импорт",
    ClientEventType.CLAIM: "Претензия",
    ClientEventType.SANCTION: "Санкция",
}

CALL_RESULT_LABELS: dict[CallResult, str] = {
    CallResult.CONNECTED: "Дозвонился, разговор состоялся",
    CallResult.NO_ANSWER: "Не дозвонился",
    CallResult.CALLBACK_LATER: "Попросил перезвонить позже",
    CallResult.WRONG_NUMBER: "Номер недоступен или неверен",
}

CLAIM_STATUS_LABELS: dict[ClaimStatus, str] = {
    ClaimStatus.NEW: "Новая",
    ClaimStatus.SENT: "Направлена клиенту",
    ClaimStatus.RECEIVED: "Получена клиентом",
    ClaimStatus.SATISFIED: "Закрыта: документы переданы",
    ClaimStatus.CANCELLED: "Отменена",
}

SANCTION_STATUS_LABELS: dict[SanctionStatus, str] = {
    SanctionStatus.PLANNED: "Запланирована",
    SanctionStatus.APPLIED: "Применена",
    SanctionStatus.CANCELLED: "Отменена",
}


def stage_label(stage: WorkStage) -> str:
    """Russian label of a work stage; the raw value as the fallback."""
    return STAGE_LABELS.get(stage, stage.value)


def dynamics_category_label(category: DynamicsCategory) -> str:
    """Russian label of a dynamics category; the raw value as the fallback."""
    return DYNAMICS_CATEGORY_LABELS.get(category, category.value)


def client_type_label(client_type: ClientType) -> str:
    """Russian label of a client type; the raw value as the fallback."""
    return CLIENT_TYPE_LABELS.get(client_type, client_type.value)


def client_types_label(client_types: Iterable[ClientType]) -> str:
    """Russian labels of a client's type set joined with ', '; '' for an empty set."""
    return ", ".join(client_type_label(client_type) for client_type in client_types)


def client_event_type_label(event_type: ClientEventType) -> str:
    """Russian label of a history event type; the raw value as the fallback."""
    return CLIENT_EVENT_TYPE_LABELS.get(event_type, event_type.value)


def call_result_label(call_result: CallResult) -> str:
    """Russian label of a call result; the raw value as the fallback."""
    return CALL_RESULT_LABELS.get(call_result, call_result.value)


def claim_status_label(status: ClaimStatus) -> str:
    """Russian label of a claim status; the raw value as the fallback."""
    return CLAIM_STATUS_LABELS.get(status, status.value)


def sanction_status_label(status: SanctionStatus) -> str:
    """Russian label of a sanction status; the raw value as the fallback."""
    return SANCTION_STATUS_LABELS.get(status, status.value)

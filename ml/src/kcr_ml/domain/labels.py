"""Russian labels of domain enums shown to the user (item 55b).

The strings mirror kcr-frontend (``src/labels.js``: ``WORK_STAGES`` and
``DYNAMICS_CATEGORY_LABELS``) verbatim, so the AI answers call the same
dictionary values the operators already see in the main interface. Enum names
("PERSISTENT", "FIRST_CALL") must never reach a user-facing reason.
"""

from __future__ import annotations

from kcr_ml.domain.model import DynamicsCategory, WorkStage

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


def stage_label(stage: WorkStage) -> str:
    """Russian label of a work stage; the raw value as the fallback."""
    return STAGE_LABELS.get(stage, stage.value)


def dynamics_category_label(category: DynamicsCategory) -> str:
    """Russian label of a dynamics category; the raw value as the fallback."""
    return DYNAMICS_CATEGORY_LABELS.get(category, category.value)

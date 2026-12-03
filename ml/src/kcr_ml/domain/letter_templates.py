"""UC-6: каталог согласованных шаблонов писем и детерминированный рендер.

Значения подставляет только код: LLM письма не пишет. Если подтверждённого
значения нет, в тексте остаётся явный маркер ``[НЕ ЗАПОЛНЕНО: <подпись>]`` и
подпись возвращается в ``missing`` — сотрудник видит пробел до отправки.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Final

MISSING_PREFIX: Final = "[НЕ ЗАПОЛНЕНО: "
MISSING_SUFFIX: Final = "]"

_PLACEHOLDER: Final = re.compile(r"\{\{([a-z_]+)\}\}")


@dataclass(frozen=True, slots=True)
class TemplateVariable:
    """One confirmed value a template can insert."""

    key: str
    label: str
    source: str


VARIABLES: Final[tuple[TemplateVariable, ...]] = (
    TemplateVariable("client_code", "Код KCR", "client"),
    TemplateVariable("organization", "Организация", "client"),
    TemplateVariable("inn", "ИНН", "client"),
    TemplateVariable("contact_person", "Контактное лицо", "client"),
    TemplateVariable("next_contact_at", "Следующий контакт", "client"),
    TemplateVariable("reporting_period", "Отчётный период", "snapshot"),
    TemplateVariable("snapshot_date", "Дата среза", "snapshot"),
    TemplateVariable("total_documents", "Всего документов", "snapshot"),
    TemplateVariable("not_transferred", "Не передано документов", "snapshot"),
    TemplateVariable("percent_not_transferred", "Доля непереданных, %", "snapshot"),
    TemplateVariable("dynamics", "Динамика", "snapshot"),
    TemplateVariable("call_date", "Дата звонка", "call"),
    TemplateVariable("call_result", "Результат звонка", "call"),
    TemplateVariable("agreement", "Договорённость", "call"),
    TemplateVariable("client_deadline", "Срок клиента", "call"),
    TemplateVariable("claim_number", "Номер претензии", "claim"),
    TemplateVariable("claim_date", "Дата претензии", "claim"),
    TemplateVariable("claim_status", "Статус претензии", "claim"),
)

_VARIABLES_BY_KEY: Final = {variable.key: variable for variable in VARIABLES}


@dataclass(frozen=True, slots=True)
class LetterTemplate:
    """One agreed letter template with its ordered placeholder set."""

    id: str
    name: str
    description: str
    subject: str
    body: str
    variable_keys: tuple[str, ...]


TEMPLATES: Final[tuple[LetterTemplate, ...]] = (
    LetterTemplate(
        id="debt_reminder",
        name="Напоминание о передаче оригиналов",
        description="Напоминание о непереданных документах с фактами последнего среза.",
        subject="Напоминание о передаче оригиналов документов",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "Напоминаем, что по состоянию на {{snapshot_date}} "
            "(отчётный период: {{reporting_period}}) организация {{organization}} "
            "числится в задолженности: не передано {{not_transferred}} "
            "из {{total_documents}} документов ({{percent_not_transferred}}).\n\n"
            "Динамика по срезу: {{dynamics}}.\n\n"
            "Просим передать оригиналы документов в ближайшее время.\n\n"
            "С уважением,\nкоманда КЦР"
        ),
        variable_keys=(
            "contact_person",
            "snapshot_date",
            "reporting_period",
            "organization",
            "not_transferred",
            "total_documents",
            "percent_not_transferred",
            "dynamics",
        ),
    ),
    LetterTemplate(
        id="call_followup",
        name="Итоги звонка клиенту",
        description="Письмо после звонка с договорённостями и сроком клиента.",
        subject="Итоги звонка по передаче оригиналов",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "Благодарим за разговор {{call_date}}. Итог звонка: {{call_result}}.\n\n"
            "Договорённость: {{agreement}}.\n"
            "Срок клиента: {{client_deadline}}.\n\n"
            "Если планы изменились, ответьте на это письмо — мы скорректируем работу.\n\n"
            "С уважением,\nкоманда КЦР"
        ),
        variable_keys=(
            "contact_person",
            "call_date",
            "call_result",
            "agreement",
            "client_deadline",
        ),
    ),
    LetterTemplate(
        id="claim_notice",
        name="Уведомление о претензии",
        description="Уведомление о претензии с номером, датой и статусом.",
        subject="Уведомление о претензии по передаче оригиналов",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "По организации {{organization}} (код KCR: {{client_code}}) "
            "зарегистрирована претензия № {{claim_number}} от {{claim_date}}.\n"
            "Статус претензии: {{claim_status}}.\n\n"
            "Просим передать оригиналы документов и связаться с нами "
            "для урегулирования ситуации.\n\n"
            "С уважением,\nкоманда КЦР"
        ),
        variable_keys=(
            "contact_person",
            "organization",
            "client_code",
            "claim_number",
            "claim_date",
            "claim_status",
        ),
    ),
)

_TEMPLATES_BY_ID: Final = {template.id: template for template in TEMPLATES}


def find_template(template_id: str) -> LetterTemplate | None:
    """Template by its stable id, or None for an unknown id."""
    return _TEMPLATES_BY_ID.get(template_id)


def variable_info(key: str) -> TemplateVariable:
    """Variable metadata by key."""
    return _VARIABLES_BY_KEY[key]


def template_variable_keys(template: LetterTemplate) -> tuple[str, ...]:
    """Ordered variable keys a template inserts."""
    return template.variable_keys


def render(template: LetterTemplate, values: dict[str, str | None]) -> tuple[str, str, list[str]]:
    """Subject and body with confirmed values; missing values become explicit markers."""
    missing: list[str] = []

    def substitute(match: re.Match[str]) -> str:
        key = match.group(1)
        value = values.get(key)
        if value:
            return value
        label = variable_info(key).label
        if label not in missing:
            missing.append(label)
        return f"{MISSING_PREFIX}{label}{MISSING_SUFFIX}"

    subject = _PLACEHOLDER.sub(substitute, template.subject)
    body = _PLACEHOLDER.sub(substitute, template.body)
    return subject, body, missing

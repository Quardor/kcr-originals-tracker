"""Agreed letter templates and deterministic variable rendering (UC-6).

The catalog is the single source of truth for agreed templates and their
variables. Rendering is a pure function: values come only from confirmed
backend data (client card, latest snapshot, a call event, the latest claim);
missing values render as an explicit marker and are reported to the caller, so
the assistant never invents them. Sending is out of scope: staff preview and
edit the draft.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

from kcr_ml.domain.model import CallResult, ClaimStatus

MISSING_PREFIX = "[НЕ ЗАПОЛНЕНО: "
MISSING_SUFFIX = "]"

# {{variable_key}} placeholder in a template subject or body.
_PLACEHOLDER = re.compile(r"\{\{\s*([a-z_]+)\s*\}\}")

# Russian wording of enum values used inside letters (content, not logic).
CALL_RESULT_LABELS: dict[str, str] = {
    CallResult.CONNECTED.value: "дозвонились",
    CallResult.NO_ANSWER.value: "не дозвонились",
    CallResult.CALLBACK_LATER.value: "договорились перезвонить позже",
    CallResult.WRONG_NUMBER.value: "указан неверный номер",
}
CLAIM_STATUS_LABELS: dict[str, str] = {
    ClaimStatus.NEW.value: "новая",
    ClaimStatus.SENT.value: "отправлена",
    ClaimStatus.RECEIVED.value: "получена клиентом",
    ClaimStatus.SATISFIED.value: "урегулирована",
    ClaimStatus.CANCELLED.value: "отменена",
}


@dataclass(frozen=True, slots=True)
class TemplateVariable:
    """One agreed variable: template key, human label and description."""

    key: str
    label: str
    description: str


@dataclass(frozen=True, slots=True)
class LetterTemplate:
    """Agreed letter template with {{placeholders}} in subject and body."""

    id: str
    name: str
    description: str
    subject: str
    body: str
    variables: tuple[TemplateVariable, ...]


CLIENT_NAME = TemplateVariable("client_name", "Название организации", "Название организации из карточки клиента")
KCR_CODE = TemplateVariable("kcr_code", "Код KCR", "Код клиента в КЦР — естественный ключ карточки")
INN = TemplateVariable("inn", "ИНН", "ИНН организации из карточки клиента")
CONTACT_PERSON = TemplateVariable("contact_person", "Контактное лицо", "Контактное лицо клиента (может отсутствовать)")
REPORTING_PERIOD = TemplateVariable("reporting_period", "Отчётный период", "Период последнего среза передачи")
NOT_TRANSFERRED = TemplateVariable("not_transferred", "Непередано документов", "Непереданных документов в срезе")
TOTAL_DOCUMENTS = TemplateVariable("total_documents", "Всего документов", "Всего документов в срезе")
PERCENT = TemplateVariable("percent", "Доля непереданных, %", "Доля непереданных в последнем срезе")
NEXT_CONTACT_AT = TemplateVariable(
    "next_contact_at", "Дата следующего контакта", "Следующий контакт по карточке/звонку"
)
CALL_RESULT = TemplateVariable("call_result", "Результат звонка", "Результат выбранного звонка")
AGREEMENT = TemplateVariable("agreement", "Договорённость по звонку", "Договорённость, зафиксированная в звонке")
CLIENT_DEADLINE = TemplateVariable("client_deadline", "Срок со стороны клиента", "Срок клиента из звонка")
CLAIM_NUMBER = TemplateVariable("claim_number", "Номер претензии", "Номер последней претензии клиента")
CLAIM_DATE = TemplateVariable("claim_date", "Дата претензии", "Дата последней претензии")
CLAIM_STATUS = TemplateVariable("claim_status", "Статус претензии", "Статус последней претензии")

VARIABLES: dict[str, TemplateVariable] = {
    variable.key: variable
    for variable in (
        CLIENT_NAME,
        KCR_CODE,
        INN,
        CONTACT_PERSON,
        REPORTING_PERIOD,
        NOT_TRANSFERRED,
        TOTAL_DOCUMENTS,
        PERCENT,
        NEXT_CONTACT_AT,
        CALL_RESULT,
        AGREEMENT,
        CLIENT_DEADLINE,
        CLAIM_NUMBER,
        CLAIM_DATE,
        CLAIM_STATUS,
    )
}


def _variables(*keys: str) -> tuple[TemplateVariable, ...]:
    return tuple(VARIABLES[key] for key in keys)


TEMPLATES: tuple[LetterTemplate, ...] = (
    LetterTemplate(
        id="debt_reminder",
        name="Напоминание о непереданных оригиналах",
        description="Напоминание передать оригиналы документов по данным последнего среза.",
        subject="Напоминание о передаче оригиналов документов ({{kcr_code}})",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "По данным сервиса контроля передачи оригиналов организация «{{client_name}}» "
            "(код KCR: {{kcr_code}}, ИНН: {{inn}}) по состоянию на {{reporting_period}} "
            "не передала {{not_transferred}} из {{total_documents}} документов ({{percent}}).\n\n"
            "Просим передать оригиналы документов в архив. Если документы уже переданы, "
            "пожалуйста, сообщите об этом.\n\n"
            "Дата следующего контакта: {{next_contact_at}}.\n\n"
            "С уважением,\nKCR Originals Tracker"
        ),
        variables=_variables(
            "client_name",
            "kcr_code",
            "inn",
            "contact_person",
            "reporting_period",
            "not_transferred",
            "total_documents",
            "percent",
            "next_contact_at",
        ),
    ),
    LetterTemplate(
        id="call_followup",
        name="Итоги телефонного разговора",
        description="Подтверждение итогов звонка: результат, договорённость, сроки, следующий контакт.",
        subject="Итоги разговора ({{kcr_code}})",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "Подтверждаем итоги телефонного разговора с организацией «{{client_name}}» "
            "(код KCR: {{kcr_code}}).\n\n"
            "Результат звонка: {{call_result}}.\n"
            "Договорённость: {{agreement}}.\n"
            "Срок со стороны клиента: {{client_deadline}}.\n"
            "Дата следующего контакта: {{next_contact_at}}.\n\n"
            "С уважением,\nKCR Originals Tracker"
        ),
        variables=_variables(
            "client_name",
            "kcr_code",
            "contact_person",
            "call_result",
            "agreement",
            "client_deadline",
            "next_contact_at",
        ),
    ),
    LetterTemplate(
        id="claim_notice",
        name="Уведомление о претензии",
        description="Уведомление клиента о зарегистрированной претензии и её текущем статусе.",
        subject="Уведомление о претензии ({{kcr_code}})",
        body=(
            "Здравствуйте, {{contact_person}}!\n\n"
            "Уведомляем, что в отношении организации «{{client_name}}» (код KCR: {{kcr_code}}) "
            "зарегистрирована претензия № {{claim_number}} от {{claim_date}}. "
            "Текущий статус: {{claim_status}}.\n\n"
            "Просим рассмотреть претензию и сообщить о решении.\n\n"
            "С уважением,\nKCR Originals Tracker"
        ),
        variables=_variables(
            "client_name",
            "kcr_code",
            "contact_person",
            "claim_number",
            "claim_date",
            "claim_status",
        ),
    ),
)


def find_template(template_id: str) -> LetterTemplate | None:
    """Agreed template by id, or None when the id is unknown."""
    return next((template for template in TEMPLATES if template.id == template_id), None)


def template_variable_keys(template: LetterTemplate) -> tuple[str, ...]:
    """Keys actually used in the template, in order of first appearance."""
    ordered: list[str] = []
    for text in (template.subject, template.body):
        for match in _PLACEHOLDER.finditer(text):
            key = match.group(1)
            if key not in ordered:
                ordered.append(key)
    return tuple(ordered)


def render(template: LetterTemplate, values: dict[str, str | None]) -> tuple[str, str, tuple[str, ...]]:
    """Fill placeholders in subject and body; missing values become explicit markers.

    Returns ``(subject, body, missing_labels)`` — labels of variables that had no
    confirmed value, so the caller can show them to the user.
    """
    missing: list[str] = []

    def fill(text: str) -> str:
        def replace(match: re.Match[str]) -> str:
            key = match.group(1)
            value = values.get(key)
            if value is not None and value != "":
                return value
            label = VARIABLES[key].label if key in VARIABLES else key
            if label not in missing:
                missing.append(label)
            return f"{MISSING_PREFIX}{label}{MISSING_SUFFIX}"

        return _PLACEHOLDER.sub(replace, text)

    subject = fill(template.subject)
    body = fill(template.body)
    return subject, body, tuple(missing)

import { useState } from 'react';
import { ErrorBox } from '../ui';
import { errorMessage } from '../../api/errors';

const KCR_CODE_PATTERN = /^[A-Z]{3}\d{5}$/;
const INN_PATTERN = /^(\d{10}|\d{12})$/;
const KPP_PATTERN = /^\d{9}$/;
const WHOLE_NUMBER_PATTERN = /^\d+$/;

// Подписи значений ClientType.java — как в форме клиента (ClientFormPage).
const CLIENT_TYPE_OPTIONS = [
  { value: 'VIP', label: 'VIP' },
  { value: 'TECH_PARTNER', label: 'Технологический партнёр' },
  { value: 'WORKS_VIA_MP', label: 'Работает через маркетплейс' },
  { value: 'NEWCOMER', label: 'Новичок' },
];

const CLIENT_TYPE_VALUES = new Set(CLIENT_TYPE_OPTIONS.map((option) => option.value));

// Колонка «тип клиента» файла может нести несколько значений через ',' или ';'.
function clientTypesFromValue(value) {
  const items = Array.isArray(value) ? value : String(value ?? '').split(/[,;]/);
  const known = items.map((item) => item.trim()).filter((item) => CLIENT_TYPE_VALUES.has(item));
  return [...new Set(known)];
}

// Поля команды в порядке колонок выгрузки; kind задаёт тип поля формы.
// Подписи — первые алиасы заголовков колонок в ClientExcelParser (бэкенд).
const CLIENT_FIELDS = [
  { name: 'kcrCode', label: 'Код KCR', required: true, hint: '3 латинские буквы + 5 цифр' },
  { name: 'organizationName', label: 'Название' },
  { name: 'inn', label: 'ИНН', hint: '10 или 12 цифр' },
  { name: 'kpp', label: 'КПП', hint: '9 цифр' },
  { name: 'clientTypes', label: 'Тип клиента', kind: 'clientTypes', hint: 'можно выбрать несколько' },
  { name: 'kcrActive', label: 'Действует ли КЦР', kind: 'boolean' },
  { name: 'kcrBlocked', label: 'Блокировка в сервисе', kind: 'boolean' },
  { name: 'internalId', label: 'Внутренний id' },
  { name: 'tariff', label: 'Тариф' },
  { name: 'ekbTravelTime', label: 'Время от Екатеринбурга' },
  { name: 'manager', label: 'ФИО менеджера' },
  { name: 'flags', label: 'Спец. признаки', kind: 'flags', hint: 'через запятую' },
  { name: 'contactPerson', label: 'Контактное лицо' },
  { name: 'contactPhone', label: 'Контактный телефон' },
  { name: 'contactEmail', label: 'Контактный email' },
  { name: 'workStartDate', label: 'Дата начала работы', kind: 'date' },
];

const SNAPSHOT_FIELDS = [
  { name: 'kcrCode', label: 'Код KCR', required: true, hint: '3 латинские буквы + 5 цифр' },
  { name: 'totalDocuments', label: 'Всего (файл)', kind: 'number', hint: 'целое число, можно оставить пустым' },
  { name: 'notTransferredDocuments', label: 'Не передано', kind: 'number', required: true, hint: 'целое число от 0' },
];

const BOOLEAN_EMPTY_LABEL = 'Не задано';

// Текстовые поля могут показать значение из файла; селекты и поле даты — только в подсказке.
function holdsRawValue(kind) {
  return kind === undefined || kind === 'number';
}

function fileValueHint(raw) {
  return raw ? `Значение из файла: «${raw}»` : 'В файле поле пустое';
}

function initialValues(fields, command, problemFields) {
  const values = {};
  for (const { name, kind } of fields) {
    let value = command ? command[name] : null;
    const raw = problemFields[name];
    if ((value === null || value === undefined) && raw !== undefined && holdsRawValue(kind)) {
      value = raw;
    }
    if (kind === 'boolean') {
      values[name] = value === true ? 'true' : value === false ? 'false' : '';
    } else if (kind === 'flags') {
      values[name] = Array.isArray(value) ? value.join(', ') : '';
    } else if (kind === 'clientTypes') {
      // команда несёт список; сырое значение файла — строка «VIP;NEWCOMER»
      values[name] = clientTypesFromValue(value ?? raw);
    } else {
      values[name] = value === null || value === undefined ? '' : String(value);
    }
  }
  return values;
}

// Пустые значения уходят как null, код приводится к верхнему регистру — как на сервере.
function buildPayload(fields, values) {
  const payload = {};
  for (const { name, kind } of fields) {
    if (kind === 'clientTypes') {
      const items = clientTypesFromValue(values[name]);
      payload[name] = items.length > 0 ? items : null;
      continue;
    }
    const raw = String(values[name] ?? '').trim();
    if (kind === 'boolean') {
      payload[name] = raw === 'true' ? true : raw === 'false' ? false : null;
    } else if (kind === 'number') {
      payload[name] = raw === '' ? null : Number(raw);
    } else if (kind === 'flags') {
      const items = raw.split(/[,;]/).map((item) => item.trim()).filter(Boolean);
      payload[name] = items.length > 0 ? items : null;
    } else {
      payload[name] = raw === '' ? null : raw;
    }
  }
  if (payload.kcrCode) {
    payload.kcrCode = payload.kcrCode.toUpperCase();
  }
  return payload;
}

function fieldError(field, value, payload) {
  if (value === null || value === undefined) {
    return field.required ? 'Заполните поле' : null;
  }
  if (field.name === 'kcrCode' && !KCR_CODE_PATTERN.test(value)) {
    return 'Код KCR — 3 латинские буквы и 5 цифр';
  }
  if (field.name === 'inn' && !INN_PATTERN.test(value)) {
    return 'ИНН — 10 или 12 цифр';
  }
  if (field.name === 'kpp' && !KPP_PATTERN.test(value)) {
    return 'КПП — 9 цифр';
  }
  if (field.kind === 'number' && !WHOLE_NUMBER_PATTERN.test(String(value))) {
    return 'Введите целое число от 0';
  }
  if (field.name === 'notTransferredDocuments' && payload.totalDocuments !== null && value > payload.totalDocuments) {
    return '«Не передано» не может быть больше «Всего»';
  }
  return null;
}

function validate(fields, payload) {
  const errors = {};
  for (const field of fields) {
    const text = fieldError(field, payload[field.name], payload);
    if (text) {
      errors[field.name] = text;
    }
  }
  return errors;
}

function fieldInput(field, value, onChange, onToggleType) {
  if (field.kind === 'boolean') {
    return (
      <select value={value} onChange={onChange}>
        <option value="">{BOOLEAN_EMPTY_LABEL}</option>
        <option value="true">Да</option>
        <option value="false">Нет</option>
      </select>
    );
  }
  if (field.kind === 'clientTypes') {
    const selected = Array.isArray(value) ? value : [];
    return (
      <div className="checkbox-group">
        {CLIENT_TYPE_OPTIONS.map((option) => (
          <label key={option.value} className="checkbox-label">
            <input
              type="checkbox"
              checked={selected.includes(option.value)}
              onChange={(event) => onToggleType(option.value, event.target.checked)}
            />
            {option.label}
          </label>
        ))}
      </div>
    );
  }
  if (field.kind === 'date') {
    return <input type="date" value={value} onChange={onChange} />;
  }
  return <input type="text" value={value} onChange={onChange} />;
}

/**
 * Форма правки проблемной строки загрузки: подставляет сохранённую команду строки,
 * а в поля, отбракованные при разборе, — значение из файла (эти поля выделены),
 * проверяет значения и отправляет их через onSave.
 */
export default function ImportRowEditForm({ type, row, problem, onSave, onSaved, onCancel }) {
  const fields = type === 'SNAPSHOTS' ? SNAPSHOT_FIELDS : CLIENT_FIELDS;
  const command = type === 'SNAPSHOTS' ? row.snapshotCommand : row.clientCommand;
    const problemFields = row.problemFields ?? {};
    const [values, setValues] = useState(() => initialValues(fields, command, problemFields));
  const [fieldErrors, setFieldErrors] = useState({});
  const [error, setError] = useState(null);
  const [saving, setSaving] = useState(false);

  // Нормализованные значения текущего ввода — чтобы подсветка проблемных полей
  // зеркалила валидацию, которая сработала бы при сохранении.
  const builtValues = buildPayload(fields, values);

  const change = (name) => (event) => {
    const { value } = event.target;
    setValues((current) => ({ ...current, [name]: value }));
  };

  const toggleType = (value, checked) => {
    setValues((current) => {
      const list = Array.isArray(current.clientTypes) ? current.clientTypes : [];
      return {
        ...current,
        clientTypes: checked ? [...list, value] : list.filter((item) => item !== value),
      };
    });
  };

  const submit = async (event) => {
    event.preventDefault();
    const payload = buildPayload(fields, values);
    const errors = validate(fields, payload);
    setFieldErrors(errors);
    if (Object.keys(errors).length > 0) {
      return;
    }
    setSaving(true);
    setError(null);
    try {
      const updated = await onSave(payload);
      onSaved(updated);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSaving(false);
    }
  };

  return (
    <form className="import-row-edit" onSubmit={submit} noValidate>
      <div className="import-row-edit-head">
        <strong>Строка №{row.rowNo}</strong>
        {problem && <span className="import-row-edit-problem">{problem}</span>}
      </div>
      <ErrorBox message={error} />
      <div className="form-grid">
          {fields.map((field) => {
            const raw = problemFields[field.name];
            // Подсвечиваем проблемное поле, только пока его текущее значение не проходит ту же
            // проверку, что и при сохранении; исправили — подсветка и подсказка исчезают.
            const problem =
              raw !== undefined && fieldError(field, builtValues[field.name], builtValues) !== null;
            // Группа чекбоксов не может лежать внутри label — для неё обёртка div.
            const FieldTag = field.kind === 'clientTypes' ? 'div' : 'label';
            return (
              <FieldTag key={field.name} className={problem ? 'field field-problem' : 'field'}>
                <span>
                  {field.label}
                  {field.required && <span className="required"> *</span>}
                  {field.hint && <span className="field-hint"> — {field.hint}</span>}
                </span>
                {fieldInput(field, values[field.name], change(field.name), toggleType)}
                {problem && <span className="field-source">{fileValueHint(raw)}</span>}
                {fieldErrors[field.name] && (
                  <span className="field-error">{fieldErrors[field.name]}</span>
                )}
              </FieldTag>
            );
          })}
      </div>
      <div className="import-row-edit-actions">
        <button type="submit" className="btn btn-primary" disabled={saving}>
          {saving ? 'Сохранение…' : 'Сохранить'}
        </button>
        <button type="button" className="btn btn-ghost" onClick={onCancel} disabled={saving}>
          Отмена
        </button>
      </div>
    </form>
  );
}

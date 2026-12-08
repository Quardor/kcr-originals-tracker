import { useState } from 'react';
import { DYNAMICS_CATEGORY_LABELS } from '../../labels';
import { FiltersToggle, SearchField, SelectField } from '../../components/ui';

export const DEFAULT_FILTERS = {
  search: '',
  clientTypes: [],
  dynamicsCategory: '',
  hasDebt: true,
  minDebt: 1,
  minUntransferredPercent: 5.0,
  maxUntransferredPercent: '',
  lowDynamics: true,
};

/** Русские подписи типов клиента; сырые енамы в пользовательском тексте не показываются. */
export const CLIENT_TYPE_LABELS = {
  VIP: 'VIP',
  TECH_PARTNER: 'Техпартнёр',
  WORKS_VIA_MP: 'Через МП',
  NEWCOMER: 'Новичок',
};

const CLIENT_TYPES = Object.entries(CLIENT_TYPE_LABELS).map(([value, label]) => ({ value, label }));

/** Запрос для предпросмотра/закрепления списка: пустые поля уходят в null (критерий выключен). */
export function buildCallListFilters(filters) {
  return {
    hasDebt: filters.hasDebt,
    minDebt: filters.minDebt ? Number(filters.minDebt) : null,
    minUntransferredPercent:
      filters.minUntransferredPercent !== '' ? Number(filters.minUntransferredPercent) : null,
    maxUntransferredPercent:
      filters.maxUntransferredPercent !== '' ? Number(filters.maxUntransferredPercent) : null,
    lowDynamics: filters.lowDynamics,
    dynamicsCategory: filters.dynamicsCategory || null,
    clientTypes: filters.clientTypes.length > 0 ? [...filters.clientTypes] : null,
    search: filters.search.trim() || null,
  };
}

/** Фильтры составления списка на обзвон: строка поиска + раскрывающаяся панель критериев. */
export default function CallListFilters({ values, onChange, onSubmit, submitting }) {
  const [open, setOpen] = useState(true);

  const toggleType = (value) => {
    const next = values.clientTypes.includes(value)
      ? values.clientTypes.filter((t) => t !== value)
      : [...values.clientTypes, value];
    onChange('clientTypes', next);
  };

  const activeCount = [
    values.hasDebt,
    values.minDebt !== '',
    values.minUntransferredPercent !== '',
    values.maxUntransferredPercent !== '',
    values.lowDynamics,
    values.dynamicsCategory,
    values.clientTypes.length > 0,
  ].filter(Boolean).length;

  return (
    <form className="filters" onSubmit={onSubmit}>
      <div className="filters-bar">
        <SearchField
          value={values.search}
          onChange={(v) => onChange('search', v)}
          placeholder="Название, код KCR или ИНН"
          ariaLabel="Поиск по названию, коду KCR или ИНН"
        />

        <FiltersToggle open={open} count={activeCount} onClick={() => setOpen((v) => !v)} />

        <div className="filters-actions">
          <button type="submit" className="btn btn-primary" disabled={submitting}>
            {submitting ? 'Загрузка предпросмотра…' : 'Предпросмотр списка'}
          </button>
        </div>
      </div>

      {open && (
        <div className="filters-panel">
          <div className="field">
            <span>Тип клиента</span>
            <div className="checkbox-group" role="group" aria-label="Тип клиента">
              {CLIENT_TYPES.map((t) => (
                <label key={t.value} className="checkbox-label">
                  <input
                    type="checkbox"
                    checked={values.clientTypes.includes(t.value)}
                    onChange={() => toggleType(t.value)}
                  />
                  {t.label}
                </label>
              ))}
            </div>
          </div>
          <SelectField
            label="Категория динамики"
            value={values.dynamicsCategory}
            onChange={(v) => onChange('dynamicsCategory', v)}
            options={[
              { value: '', label: 'Любая категория' },
              ...Object.entries(DYNAMICS_CATEGORY_LABELS).map(([value, label]) => ({ value, label })),
            ]}
          />
          <div className="field">
            <span>Динамика</span>
            <label className="checkbox-label">
              <input
                type="checkbox"
                checked={values.lowDynamics}
                onChange={(e) => onChange('lowDynamics', e.target.checked)}
              />
              Только низкая
            </label>
          </div>
          <div className="field">
            <span>Долг</span>
            <label className="checkbox-label">
              <input
                type="checkbox"
                checked={values.hasDebt}
                onChange={(e) => onChange('hasDebt', e.target.checked)}
              />
              Только с долгом
            </label>
          </div>
          <label className="field">
            <span>Мин. долг (документов)</span>
            <input
              type="number"
              min="0"
              value={values.minDebt}
              onChange={(e) => onChange('minDebt', e.target.value)}
            />
          </label>
          <label className="field">
            <span>Мин. % непереданных</span>
            <input
              type="number"
              step="0.1"
              min="0"
              max="100"
              placeholder="5.0"
              value={values.minUntransferredPercent}
              onChange={(e) => onChange('minUntransferredPercent', e.target.value)}
            />
            <span className="field-hint">Порог ТЗ: от 5% (новички с риском включаются всегда)</span>
          </label>
          <label className="field">
            <span>Макс. % непереданных</span>
            <input
              type="number"
              step="0.1"
              min="0"
              max="100"
              placeholder="Любой"
              value={values.maxUntransferredPercent}
              onChange={(e) => onChange('maxUntransferredPercent', e.target.value)}
            />
          </label>
        </div>
      )}
    </form>
  );
}

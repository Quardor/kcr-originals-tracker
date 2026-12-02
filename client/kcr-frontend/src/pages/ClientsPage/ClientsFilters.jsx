import { useState } from 'react';
import { WORK_STAGES } from '../../labels';
import './ClientsFilters.css';

export const SORT_FIELDS = [
  { value: 'kcrCode', label: 'Код KCR' },
  { value: 'organizationName', label: 'Организация' },
  { value: 'inn', label: 'ИНН' },
  { value: 'stage', label: 'Этап' },
  { value: 'nextContactAt', label: 'Следующий контакт' },
  { value: 'id', label: 'ID' },
];

const CLIENT_TYPES = [
  { value: '', label: 'Любой' },
  { value: 'VIP', label: 'VIP' },
  { value: 'TECH_PARTNER', label: 'Техпартнёр' },
  { value: 'WORKS_VIA_MP', label: 'Через МП' },
  { value: 'NEWCOMER', label: 'Новичок' },
];

const TRI_STATE = [
  { value: '', label: 'Любой' },
  { value: 'true', label: 'Да' },
  { value: 'false', label: 'Нет' },
];

function SelectField({ label, value, onChange, options }) {
  return (
    <label className="field">
      <span>{label}</span>
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        {options.map((o) => (
          <option key={o.value} value={o.value}>{o.label}</option>
        ))}
      </select>
    </label>
  );
}

/** Строка поиска + раскрывающаяся панель расширенных фильтров. */
export default function ClientsFilters({ values, onChange, onSearch }) {
  const [open, setOpen] = useState(false);

  const activeCount = [values.clientType, values.kcrActive, values.kcrBlocked, values.flag.trim(), values.stage]
    .filter(Boolean).length;

  return (
    <div className="clients-filters">
      <div className="clients-filters-bar">
        <label className="search-field">
          <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
            <circle cx="7" cy="7" r="4.75" fill="none" stroke="currentColor" strokeWidth="1.6" />
            <path d="M10.6 10.6L14 14" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" />
          </svg>
          <input
            type="search"
            placeholder="Код КЦР или ИНН"
            aria-label="Поиск по коду KCR или ИНН"
            value={values.search}
            onChange={(e) => onSearch(e.target.value)}
          />
        </label>

        <button
          type="button"
          className={`btn filters-toggle ${open ? 'is-open' : ''}`}
          aria-expanded={open}
          onClick={() => setOpen((v) => !v)}
        >
          <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
            <path d="M2 4h12M2 8h12M2 12h12" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
            <circle cx="5" cy="4" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
            <circle cx="11" cy="8" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
            <circle cx="6.5" cy="12" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
          </svg>
          Фильтры
          {activeCount > 0 && <span className="filters-count">{activeCount}</span>}
        </button>
      </div>

      {open && (
        <div className="clients-filters-panel">
          <SelectField label="Тип клиента" value={values.clientType} onChange={(v) => onChange('clientType', v)} options={CLIENT_TYPES} />
          <SelectField label="KCR действует" value={values.kcrActive} onChange={(v) => onChange('kcrActive', v)} options={TRI_STATE} />
          <SelectField label="KCR заблокирован" value={values.kcrBlocked} onChange={(v) => onChange('kcrBlocked', v)} options={TRI_STATE} />
          <label className="field">
            <span>Признак</span>
            <input
              placeholder="Например, VIP"
              value={values.flag}
              onChange={(e) => onChange('flag', e.target.value)}
            />
          </label>
          <SelectField
            label="Этап работы"
            value={values.stage}
            onChange={(v) => onChange('stage', v)}
            options={[{ value: '', label: 'Любой' }, ...WORK_STAGES]}
          />
          <SelectField label="Сортировка" value={values.sortBy} onChange={(v) => onChange('sortBy', v)} options={SORT_FIELDS} />
          <SelectField
            label="Порядок"
            value={values.sortDir}
            onChange={(v) => onChange('sortDir', v)}
            options={[
              { value: 'asc', label: 'По возрастанию' },
              { value: 'desc', label: 'По убыванию' },
            ]}
          />
        </div>
      )}
    </div>
  );
}

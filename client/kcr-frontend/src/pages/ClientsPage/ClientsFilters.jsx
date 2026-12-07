import { useState } from 'react';
import { WORK_STAGES } from '../../labels';
import { FiltersToggle, SearchField, SelectField } from '../../components/ui';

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

/** Строка поиска + раскрывающаяся панель расширенных фильтров. */
export default function ClientsFilters({ values, onChange, onSearch }) {
  const [open, setOpen] = useState(false);

  const activeCount = [values.clientType, values.kcrActive, values.kcrBlocked, values.flag.trim(), values.stage]
    .filter(Boolean).length;

  return (
    <div className="filters">
      <div className="filters-bar">
        <SearchField
          value={values.search}
          onChange={onSearch}
          placeholder="Код КЦР или ИНН"
          ariaLabel="Поиск по коду KCR или ИНН"
        />

        <FiltersToggle open={open} count={activeCount} onClick={() => setOpen((v) => !v)} />
      </div>

      {open && (
        <div className="filters-panel">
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

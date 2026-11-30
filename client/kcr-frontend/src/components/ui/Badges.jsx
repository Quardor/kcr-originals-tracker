import { dynamicsCategoryLabel, stageLabel } from '../../labels';

const CLIENT_TYPE_LABELS = {
  VIP: 'VIP',
  TECH_PARTNER: 'Технологический партнёр',
  WORKS_VIA_MP: 'Работает через МП',
  NEWCOMER: 'Новичок',
};

export function clientTypeLabel(type) {
  return CLIENT_TYPE_LABELS[type] ?? type ?? '—';
}

export function ClientTypeBadge({ type }) {
  if (!type) return <span className="muted">—</span>;
  return (
    <span className={`badge badge-type-${type.toLowerCase().replace(/_/g, '-')}`}>
      {clientTypeLabel(type)}
    </span>
  );
}

export function StageBadge({ stage }) {
  return <span className={`badge badge-stage-${(stage ?? '').toLowerCase()}`}>{stageLabel(stage)}</span>;
}

/** Триады булевых полей клиента: null = «нет данных в выгрузке». */
export function TriStateBadge({ value, positive, negative }) {
  if (value === null || value === undefined) return <span className="muted">нет данных</span>;
  return <span className={`badge ${value ? 'badge-on' : 'badge-off'}`}>{value ? positive : negative}</span>;
}

export function DynamicsBadge({ category }) {
  if (!category) return <span className="muted">—</span>;
  return (
    <span className={`badge badge-dynamics-${category.toLowerCase()}`}>{dynamicsCategoryLabel(category)}</span>
  );
}

import { useMemo, useState } from 'react';
import { formatPercent } from '../../utils/format';
import { sortSnapshots } from './KpiStrip';
import './SnapshotsTab.css';

function formatSnapshotDate(value) {
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value ?? '');
  return match ? `${match[3]}.${match[2]}.${match[1]}` : (value ?? '—');
}

/** Динамика: от старых срезов к новым, ширина полосок — относительно максимума. */
function Trend({ snapshots }) {
  const recent = snapshots.slice(0, 6).reverse();
  if (recent.length < 2) return null;
  const max = Math.max(...recent.map((s) => s.notTransferredDocuments), 1);
  const first = recent[0].notTransferredDocuments;
  const last = recent[recent.length - 1].notTransferredDocuments;

  return (
    <div className="trend">
      <div className="trend-summary">
        <span className="trend-label">Не передано</span>
        <div className="trend-numbers">
          {first} <span aria-hidden="true">→</span> {last}
        </div>
        <span className="trend-note">за {recent.length} последних срезов</span>
      </div>
      <ul className="trend-bars">
        {recent.map((s) => (
          <li key={s.id}>
            <span className="trend-date">{formatSnapshotDate(s.snapshotDate).slice(0, 5)}</span>
            <div className="progress">
              <div className="progress-fill" style={{ width: `${(s.notTransferredDocuments / max) * 100}%` }} />
            </div>
            <strong>{s.notTransferredDocuments}</strong>
          </li>
        ))}
      </ul>
    </div>
  );
}

export default function SnapshotsTab({ snapshots }) {
  const [filter, setFilter] = useState('');

  const sorted = useMemo(() => sortSnapshots(snapshots), [snapshots]);
  const visible = useMemo(() => {
    const q = filter.trim().toLowerCase();
    return q ? sorted.filter((s) => String(s.reportingPeriod ?? '').toLowerCase().includes(q)) : sorted;
  }, [sorted, filter]);

  return (
    <section className="card">
      <div className="section-head">
        <div>
          <h2>Срезы передачи документов</h2>
          <p className="muted snapshots-sub">Каждый срез хранится отдельно и не перезаписывается</p>
        </div>
        <input
          className="snapshots-filter"
          placeholder="Фильтр по периоду"
          aria-label="Фильтр по отчётному периоду"
          value={filter}
          onChange={(e) => setFilter(e.target.value)}
        />
      </div>

      {!filter && <Trend snapshots={sorted} />}

      <div className="table-wrap">
        <table className="table">
          <thead>
            <tr>
              <th>Дата среза</th>
              <th>Период</th>
              <th>Всего</th>
              <th>Не передано</th>
              <th className="col-percent">Доля</th>
            </tr>
          </thead>
          <tbody>
            {visible.length === 0 && (
              <tr>
                <td colSpan={5} className="table-empty">
                  {filter.trim() ? 'Срезов с таким периодом не найдено' : 'Срезов пока нет'}
                </td>
              </tr>
            )}
            {visible.map((s) => (
              <tr key={s.id}>
                <td>{formatSnapshotDate(s.snapshotDate)}</td>
                <td>{s.reportingPeriod}</td>
                <td>{s.totalDocuments ?? '—'}</td>
                <td>{s.notTransferredDocuments}</td>
                <td className="col-percent">
                  {s.percentNotTransferred == null ? (
                    <span className="muted">—</span>
                  ) : (
                    <div className="percent-cell">
                      <div className="progress">
                        <div
                          className={`progress-fill ${s.percentNotTransferred >= 5 ? 'progress-warn' : ''}`}
                          style={{ width: `${Math.min(s.percentNotTransferred, 100)}%` }}
                        />
                      </div>
                      <span>{formatPercent(s.percentNotTransferred)}</span>
                    </div>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="hint">
        Порог включения в обзвон — доля непереданных от 5% (кроме новичков). Срезы добавляются импортом.
      </p>
    </section>
  );
}

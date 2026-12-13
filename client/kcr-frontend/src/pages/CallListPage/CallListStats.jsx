import { SegmentBar } from '../../components/ui';
import { formatDateTime } from '../../labels';
import { formatDay } from '../../utils/format';

/** Сводка по закреплённому списку: занятость операторов, свободные клиенты и дата составления. */
export default function CallListStats({ callList, onClear, canClear }) {
  if (callList === null) return <div className="stats-band stats-band-placeholder" aria-hidden="true" />;

  const clients = callList.clients ?? [];
  // Клиенты в ответе — страница пагинации, всего в списке totalClients;
  // «в работе» считает сервер по всему списку (inWorkCount), срез страницы — запас для старого формата
  const total = callList.totalClients ?? clients.length;
  const inWork =
    callList.inWorkCount ?? clients.filter((client) => client.assigneeId != null).length;
  const free = total - inWork;
  const ratio = total ? inWork / total : 0;
  const inWorkShare = total ? Math.round((inWork / total) * 100) : 0;
  const freeShare = total ? Math.round((free / total) * 100) : 0;

  return (
    <section className="stats-band" aria-label="Сводка по списку на обзвон">
      <div className="stat stat-primary">
        <span className="stat-label">В работе у операторов</span>
        <div className="stat-primary-row">
          <div className="stat-value-group">
            <span className="stat-value stat-value-xl">{inWork}</span>
            <span className="stat-of">из {total} клиентов</span>
          </div>
          <div className="stat-progress">
            <span className="stat-percent">{inWorkShare}%</span>
            <SegmentBar ratio={ratio} />
          </div>
        </div>
      </div>

      <div className="stat">
        <span className="stat-label">Свободны к обзвону</span>
        <span className="stat-value">{free}</span>
        <span className="stat-note">{freeShare}% клиентов в списке</span>
      </div>

      <div className="stat">
        <span className="stat-label">Список составлен</span>
        <span className="stat-value stat-date">
          {callList.updatedAt ? formatDay(callList.updatedAt) : '—'}
        </span>
        <span className="stat-note">
          {callList.updatedAt
            ? `${callList.updatedByDisplayName ?? 'администратором'} · ${formatDateTime(callList.updatedAt)}`
            : 'Ещё не составлен'}
        </span>
        {canClear && (
          <button type="button" className="btn btn-ghost btn-sm stat-clear" onClick={onClear}>
            Очистить список
          </button>
        )}
      </div>
    </section>
  );
}

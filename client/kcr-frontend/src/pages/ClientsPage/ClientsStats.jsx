import { Link } from 'react-router-dom';
import { SegmentBar } from '../../components/ui';

export default function ClientsStats({ stats }) {
  if (!stats) return <div className="stats-band stats-band-placeholder" aria-hidden="true" />;

  const inWork = Math.max(stats.total - stats.free, 0);
  const ratio = stats.total ? inWork / stats.total : 0;
  const freeShare = stats.total ? Math.round((stats.free / stats.total) * 100) : 0;

  return (
    <section className="stats-band" aria-label="Сводка по реестру">
      <div className="stat stat-primary">
        <span className="stat-label">В работе у операторов</span>
        <div className="stat-primary-row">
          <div className="stat-value-group">
            <span className="stat-value stat-value-xl">{inWork}</span>
            <span className="stat-of">из {stats.total} клиентов</span>
          </div>
          <div className="stat-progress">
            <span className="stat-percent">{Math.round(ratio * 100)}%</span>
            <SegmentBar ratio={ratio} />
          </div>
        </div>
      </div>

      <div className="stat">
        <span className="stat-label">Свободные клиенты</span>
        <span className="stat-value">{stats.free}</span>
        <span className="stat-note">{freeShare}% клиентов в реестре</span>
      </div>

      <div className="stat">
        <span className="stat-label">Контакты сегодня</span>
        <span className="stat-value">{stats.today}</span>
        <Link to="/today" className="stat-note stat-note-link">
          Открыть задачи на сегодня
        </Link>
      </div>
    </section>
  );
}

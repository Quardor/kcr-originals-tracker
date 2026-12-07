import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { fetchTodayWorklist } from '../../api/worklist';
import { errorMessage } from '../../api/errors';
import { useAuth } from '../../auth/AuthContext';
import Pagination from '../../components/Pagination/Pagination';
import { ErrorBox, PageHeader, Spinner } from '../../components/ui';
import { stageLabel } from '../../labels';
import { contactState, formatDay, formatFullDate } from '../../utils/format';
import './TodayPage.css';

function TaskRow({ client }) {
  return (
    <li>
      <Link to={`/clients/${client.id}`} className="task-row">
        <div className="task-when">
          <span className="task-day">{formatDay(client.nextContactAt)}</span>
          <span className={`task-state task-state-${contactState(client.nextContactAt)}`}>
            {contactState(client.nextContactAt) === 'overdue' ? 'Просрочен' : 'Сегодня'}
          </span>
        </div>
        <div className="cell-stack">
          <strong>{client.organizationName ?? client.kcrCode}</strong>
          <span className="cell-code">{client.kcrCode}</span>
        </div>
        <span className="task-stage">{stageLabel(client.stage)}</span>
        <span className="task-assignee">{client.assigneeDisplayName ?? 'Не взят'}</span>
        <span className="task-arrow" aria-hidden="true">→</span>
      </Link>
    </li>
  );
}

function TaskSection({ title, subtitle, clients }) {
  if (clients.length === 0) return null;
  return (
    <section className="task-section">
      <h2>{title} · {clients.length}</h2>
      <p className="muted">{subtitle}</p>
      <ul className="task-list">
        {clients.map((client) => (
          <TaskRow key={client.id} client={client} />
        ))}
      </ul>
    </section>
  );
}

/**
 * «Сегодня нужно» (сценарий ТЗ): клиенты, по которым наступил срок следующего
 * действия. Оператор видит своих, администратор — всех.
 */
export default function TodayPage() {
  const { isAdmin } = useAuth();

  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(() => fetchTodayWorklist({ page, size }), [page, size]);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    load()
      .then((result) => {
        if (!cancelled) setData(result);
      })
      .catch((err) => {
        if (!cancelled) setError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [load]);

  const clients = data?.content ?? [];
  const overdue = clients.filter((c) => contactState(c.nextContactAt) === 'overdue');
  const dueToday = clients.filter((c) => contactState(c.nextContactAt) !== 'overdue');
  const next = dueToday[0] ?? overdue[0];

  return (
    <>
      <PageHeader
        title="Задачи на сегодня"
        subtitle={
          <>
            {formatFullDate()}
            {isAdmin && ' · показаны контакты всех операторов'}
          </>
        }
        actions={<Link to="/clients" className="btn">Реестр клиентов</Link>}
      />

      <ErrorBox message={error} />

      {loading && !data ? (
        <Spinner />
      ) : (
        <>
          {next && (
            <section className="today-hero">
              <div className="today-hero-when">
                <span className="today-hero-label">Ближайший контакт</span>
                <span className="today-hero-day">{formatDay(next.nextContactAt)}</span>
              </div>
              <div className="today-hero-client">
                <h2>{next.organizationName ?? next.kcrCode}</h2>
                <p>{stageLabel(next.stage)} · {next.kcrCode}</p>
              </div>
              <Link to={`/clients/${next.id}`} className="btn btn-on-dark">
                Открыть карточку
              </Link>
            </section>
          )}

          {clients.length === 0 && (
            <p className="today-empty">Контактов на сегодня нет — всё под контролем.</p>
          )}

          <TaskSection title="Просрочен" subtitle="Срок следующего контакта уже прошёл" clients={overdue} />
          <TaskSection
            title="На сегодня"
            subtitle={isAdmin ? 'Контакты по времени' : 'Мои контакты по времени'}
            clients={dueToday}
          />

          {data && data.totalPages > 1 && (
            <Pagination
              page={data.page}
              size={data.size}
              totalElements={data.totalElements}
              totalPages={data.totalPages}
              noun="клиентов"
              onPage={setPage}
              onSize={(newSize) => {
                setSize(newSize);
                setPage(0);
              }}
            />
          )}
        </>
      )}
    </>
  );
}

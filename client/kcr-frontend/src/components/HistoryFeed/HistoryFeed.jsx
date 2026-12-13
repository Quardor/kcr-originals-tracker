import { useCallback, useEffect, useState } from 'react';
import { fetchEvents } from '../../api/events';
import { errorMessage } from '../../api/errors';
import Pagination from '../Pagination/Pagination';
import { ErrorBox, SelectField, Spinner } from '../ui';
import { callResultLabel, EVENT_TYPE_LABELS, eventTypeLabel } from '../../labels';
import { formatDay } from '../../utils/format';
import './HistoryFeed.css';

function timeOf(iso) {
  const date = iso ? new Date(iso) : null;
  if (!date || Number.isNaN(date.getTime())) return '';
  return date.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
}

function eventTitle(event) {
  const base = eventTypeLabel(event.type);
  return event.type === 'CALL' && event.callResult ? `${base} · ${callResultLabel(event.callResult)}` : base;
}

/**
 * Единая история клиента (§11.2): хронологически от новых событий к старым,
 * с датой, временем и автором. `version` инкрементируется родителем, чтобы
 * перечитать ленту после новой записи.
 */
export default function HistoryFeed({ clientId, version = 0 }) {
  const [size, setSize] = useState(20);
  // Фильтр по типу события; '' — все события (параметр type в запрос не входит)
  const [type, setType] = useState('');
  // Новая запись попадает на первую страницу: если лента перечиталась (version), когда
  // открыта другая страница, показываем снова первую — иначе запись «не появляется».
  const [paging, setPaging] = useState({ version, page: 0 });
  const page = paging.version === version ? paging.page : 0;
  const setPage = (next) => setPaging({ version, page: next });
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(
    () => fetchEvents(clientId, type ? { page, size, type } : { page, size }),
    [clientId, page, size, type]
  );

  // Смена фильтра возвращает на первую страницу ленты
  const changeType = (next) => {
    setType(next);
    setPaging({ version, page: 0 });
  };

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
  }, [load, version]);

  return (
    <div className="history-feed">
      <div className="history-filter">
        <SelectField
          label="Тип событий"
          value={type}
          onChange={changeType}
          options={[
            { value: '', label: 'Все события' },
            ...Object.entries(EVENT_TYPE_LABELS).map(([value, label]) => ({ value, label })),
          ]}
        />
      </div>
      <ErrorBox message={error} />
      {loading && !data ? (
        <Spinner />
      ) : (
        <>
          {data?.content?.length === 0 && <p className="table-empty">История пока пуста</p>}
          <ol className="timeline">
            {data?.content?.map((event) => (
              <li key={event.id} className="timeline-item">
                <div className="timeline-when">
                  <span className="timeline-day">{formatDay(event.createdAt)}</span>
                  <span className="timeline-time">{timeOf(event.createdAt)}</span>
                </div>
                <span className={`timeline-dot timeline-dot-${(event.type ?? '').toLowerCase()}`} aria-hidden="true" />
                <div className="timeline-body">
                  <h3>{eventTitle(event)}</h3>
                  {event.comment && <p className="event-comment">{event.comment}</p>}
                  {event.type === 'CALL' && (
                    <dl className="event-details">
                      {event.agreement && <div><dt>Договорённость</dt><dd>{event.agreement}</dd></div>}
                      {event.clientDeadline && <div><dt>Срок клиента</dt><dd>{formatDay(event.clientDeadline)}</dd></div>}
                      {event.nextContactAt && <div><dt>Следующий контакт</dt><dd>{formatDay(event.nextContactAt)}</dd></div>}
                      {event.recordUrl && (
                        <div>
                          <dt>Запись</dt>
                          <dd><a href={event.recordUrl} target="_blank" rel="noreferrer">прослушать</a></dd>
                        </div>
                      )}
                    </dl>
                  )}
                  <span className="event-meta">{event.authorDisplayName ?? 'Система'}</span>
                </div>
              </li>
            ))}
          </ol>

          {data && data.totalPages > 1 && (
            <Pagination
              page={data.page}
              size={data.size}
              totalElements={data.totalElements}
              totalPages={data.totalPages}
              noun="событий"
              onPage={setPage}
              onSize={(newSize) => {
                setSize(newSize);
                setPage(0);
              }}
            />
          )}
        </>
      )}
    </div>
  );
}

import { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import {
  applyImportSession,
  discardImportSession,
  downloadImportSessionFile,
  fetchImportSessions,
} from '../../api/imports';
import { errorMessage } from '../../api/errors';
import { formatDay, formatFileSize } from '../../utils/format';
import { formatDateTime, importSessionStatusLabel, importTypeLabel } from '../../labels';
import ImportSessionView from '../../components/ImportSessionView/ImportSessionView';
import Pagination from '../../components/Pagination/Pagination';
import { ErrorBox, PageHeader, Spinner } from '../../components/ui';
import './ImportSessionsPage.css';

const STATUS_OPTIONS = [
  { value: '', label: 'Все' },
  { value: 'PREVIEWED', label: importSessionStatusLabel('PREVIEWED') },
  { value: 'APPLIED', label: importSessionStatusLabel('APPLIED') },
  { value: 'REJECTED', label: importSessionStatusLabel('REJECTED') },
];

const PAGE_SIZE = 20;

/** Компактные счётчики ячейки «Счётчики». */
function countersText(session) {
  const parts = [`строк ${session.rowsTotal}`];
  if (session.importType === 'CLIENTS') {
    parts.push(`создано ${session.createCount}`, `обновлено ${session.updateCount}`);
  } else {
    parts.push(`создано ${session.createCount}`, `без клиента ${session.unmatchedCount}`);
  }
  parts.push(`проблем ${session.issueCount}`);
  return parts.join(' · ');
}

/** Вторая строка ячейки «Тип» у срезов: период и дата среза. */
function snapshotSubText(session) {
  return [
    session.reportingPeriod ? `период: ${session.reportingPeriod}` : null,
    session.snapshotDate ? `дата среза: ${formatDay(session.snapshotDate)}` : null,
  ]
    .filter(Boolean)
    .join(' · ');
}

/** Скачивание Blob по имени файла сессии. */
function saveBlob(blob, fileName) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName || 'import.xlsx';
  document.body.appendChild(link);
  link.click();
  link.remove();
  URL.revokeObjectURL(url);
}

/**
 * Строка списка загрузок. Действия зависят от статуса: подтвердить и отменить —
 * только для предпросмотра, файл удалён у отменённых.
 */
function SessionRow({ session, isOpen, busyKind, disabled, onToggle, onAction }) {
  const isClients = session.importType === 'CLIENTS';
  const sub = isClients ? null : snapshotSubText(session);

  return (
    <tr>
      <td>{formatDateTime(session.createdAt)}</td>
      <td>
        <div className="cell-stack">
          <span>{importTypeLabel(session.importType)}</span>
          {sub && <span className="cell-stack-sub">{sub}</span>}
        </div>
      </td>
      <td>
        <div className="cell-stack">
          <span className="sessions-file-name">{session.fileName}</span>
          <span className="cell-stack-sub">{formatFileSize(session.fileSizeBytes)}</span>
        </div>
      </td>
      <td>{session.createdByDisplayName ?? '—'}</td>
      <td>
        <span className={`badge badge-import-${session.status.toLowerCase()}`}>
          {importSessionStatusLabel(session.status)}
        </span>
      </td>
      <td className="sessions-counters">{countersText(session)}</td>
      <td>
        {session.status === 'REJECTED'
          ? `${session.rejectedByDisplayName ?? '—'} (отменил)`
          : session.appliedByDisplayName ?? '—'}
      </td>
      <td className="sessions-actions">
        <div className="sessions-actions-row">
          <button type="button" className="btn" disabled={disabled} onClick={() => onToggle(session.id)}>
            {isOpen ? 'Закрыть' : 'Открыть'}
          </button>
          {session.status === 'PREVIEWED' && (
            <>
              <button
                type="button"
                className="btn btn-primary"
                disabled={disabled}
                onClick={() => onAction(session, 'apply')}
              >
                {busyKind === 'apply' ? 'Подтверждение…' : 'Подтвердить'}
              </button>
              <button
                type="button"
                className="btn"
                disabled={disabled}
                onClick={() => onAction(session, 'discard')}
              >
                {busyKind === 'discard' ? 'Отмена…' : 'Отменить'}
              </button>
            </>
          )}
          {session.status !== 'REJECTED' && (
            <button
              type="button"
              className="btn"
              disabled={disabled}
              onClick={() => onAction(session, 'download')}
            >
              {busyKind === 'download' ? 'Скачивание…' : 'Скачать файл'}
            </button>
          )}
        </div>
      </td>
    </tr>
  );
}

/**
 * История загрузок (сессий импорта): фильтры по статусу и «моим», постраничная таблица.
 * «Открыть» показывает карточку сессии <ImportSessionView> над таблицей; подтверждение
 * и отмена прямо из строки перечитывают список.
 */
export default function ImportSessionsPage() {
  const [searchParams] = useSearchParams();

  // Фильтры и пагинация; смена фильтра сбрасывает страницу на первую.
  const [status, setStatus] = useState('');
  const [mine, setMine] = useState(false);
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(PAGE_SIZE);

  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  // Открытая сессия: id из ?id= (цель ссылок с других страниц) или выбранный в таблице ряд.
  const [openId, setOpenId] = useState(() => {
    const id = Number(searchParams.get('id'));
    return Number.isInteger(id) && id > 0 ? id : null;
  });

  // Действие в полёте: { id, kind } — блокируем кнопки только этого ряда.
  const [busy, setBusy] = useState(null);
  const [actionError, setActionError] = useState(null);

  // Меняется после действий по строкам и из карточки сессии: статус и счётчики устарели.
  const [reloadKey, setReloadKey] = useState(0);
  const reloadList = () => setReloadKey((n) => n + 1);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    fetchImportSessions({ status: status || undefined, mine: mine || undefined, page, size })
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
  }, [status, mine, page, size, reloadKey]);

  const changeStatus = (value) => {
    setStatus(value);
    setPage(0);
  };

  const changeMine = (checked) => {
    setMine(checked);
    setPage(0);
  };

  const runAction = async (session, kind) => {
    setActionError(null);
    setBusy({ id: session.id, kind });
    try {
      if (kind === 'apply') {
        await applyImportSession(session.id);
      } else if (kind === 'discard') {
        await discardImportSession(session.id);
      } else {
        const blob = await downloadImportSessionFile(session.id);
        saveBlob(blob, session.fileName);
        return; // скачивание список не меняет
      }
    } catch (err) {
      if (kind === 'apply' && err?.code === 'IMPORT_SESSION_STALE') {
        setActionError(`${errorMessage(err)} Откройте загрузку и нажмите «Пересчитать превью».`);
      } else {
        setActionError(errorMessage(err));
      }
    } finally {
      setBusy(null);
    }
    reloadList();
  };

  const runRowAction = (session, kind) => {
    if (kind === 'discard' && !window.confirm('Отменить эту загрузку? Строки и файл будут удалены, подтвердить её будет нельзя.')) {
      return;
    }
    runAction(session, kind);
  };

  // Карточка изменила сессию (применили, пересчитали, отменили внутри неё).
  const handleViewChange = () => reloadList();

  // Сессию подтвердил или отменил кто-то другой: карточка отдаёт готовое сообщение.
  const handleViewConflict = (message) => {
    setActionError(message);
    reloadList();
  };

  const sessions = data?.content ?? [];

  return (
    <>
      <PageHeader
        back={
          <Link to="/import" className="back-link">
            ← К импорту
          </Link>
        }
        title="История загрузок"
        subtitle="Загрузки импорта клиентов и срезов передачи"
      />

      <div className="sessions-filters">
        <label className="field">
          <span>Статус</span>
          <select value={status} onChange={(e) => changeStatus(e.target.value)}>
            {STATUS_OPTIONS.map((option) => (
              <option key={option.value} value={option.value}>
                {option.label}
              </option>
            ))}
          </select>
        </label>
        <label className="sessions-mine">
          <input type="checkbox" checked={mine} onChange={(e) => changeMine(e.target.checked)} />
          Мои загрузки
        </label>
      </div>

      <ErrorBox message={error} />
      <ErrorBox message={actionError} />

      {openId != null && (
        <div className="sessions-open">
          <ImportSessionView
            sessionId={openId}
            onChange={handleViewChange}
            onConflict={handleViewConflict}
          />
        </div>
      )}

      {loading && !data ? (
        <Spinner />
      ) : (
        <div className="table-card">
          <div className="table-wrap">
            <table className="table sessions-table">
              <thead>
                <tr>
                  <th>Дата</th>
                  <th>Тип</th>
                  <th>Файл</th>
                  <th>Кто загрузил</th>
                  <th>Статус</th>
                  <th>Счётчики</th>
                  <th>Кто подтвердил</th>
                  <th>Действия</th>
                </tr>
              </thead>
              <tbody>
                {sessions.length === 0 ? (
                  <tr>
                    <td className="table-empty" colSpan={8}>
                      Загрузок не найдено
                    </td>
                  </tr>
                ) : (
                  sessions.map((session) => (
                    <SessionRow
                      key={session.id}
                      session={session}
                      isOpen={openId === session.id}
                      busyKind={busy?.id === session.id ? busy.kind : null}
                      disabled={busy?.id === session.id}
                      onToggle={(id) => setOpenId((prev) => (prev === id ? null : id))}
                      onAction={runRowAction}
                    />
                  ))
                )}
              </tbody>
            </table>
          </div>
          {data && (
            <Pagination
              page={data.page}
              size={data.size}
              totalElements={data.totalElements}
              totalPages={data.totalPages}
              noun="загрузок"
              onPage={setPage}
              onSize={(nextSize) => {
                setSize(nextSize);
                setPage(0);
              }}
            />
          )}
        </div>
      )}
    </>
  );
}

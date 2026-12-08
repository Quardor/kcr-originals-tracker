import { Fragment, useEffect, useState } from 'react';
import {
  applyImportSession,
  discardImportSession,
  downloadImportSessionFile,
  fetchImportSession,
  fetchImportSessionRows,
  refreshImportSession,
  updateImportSessionRow,
} from '../../api/imports';
import { errorMessage } from '../../api/errors';
import { formatDay, formatFileSize } from '../../utils/format';
import { formatDateTime, importSessionStatusLabel, importTypeLabel } from '../../labels';
import Pagination from '../Pagination/Pagination';
import { ErrorBox, Spinner, Tabs } from '../ui';
import CodesList from './CodesList';
import ImportRowEditForm from './ImportRowEditForm';
import './ImportSessionView.css';

const ACTION_LABELS = {
  CREATE: 'Создание',
  UPDATE: 'Обновление',
  UNCHANGED: 'Без изменений',
  UNMATCHED: 'Без клиента',
  ISSUE: 'Проблема',
  SKIPPED: 'Пропущено',
};

// Бейджи кодов — первая страница строк по действию, дальше «показать все N».
const CODES_PAGE_SIZE = 20;

// Править можно только проблемные строки — и только пока загрузка не подтверждена.
const EDITABLE_ACTIONS = ['ISSUE', 'SKIPPED', 'UNMATCHED'];

/** Проблема строки; у ISSUE к сообщению добавляется адрес: «Лист, строка N, колонка X». */
function problemText(row) {
  if (!row.message) return '';
  const place = [
    row.sheet,
    row.excelRow != null ? `строка ${row.excelRow}` : null,
    row.excelColumn ? `колонка ${row.excelColumn}` : null,
  ].filter(Boolean);
  return place.length ? `${place.join(', ')} — ${row.message}` : row.message;
}

function Counter({ value, label }) {
  return (
    <div className="import-counter">
      <span className="import-counter-value">{value ?? 0}</span>
      <span className="import-counter-label">{label}</span>
    </div>
  );
}

/**
 * Карточка одной загрузки (сессии импорта): заголовок, счётчики, бейджи кодов,
 * постраничные строки и действия по статусу. Сама читает свои данные — её показывают
 * и после предпросмотра на странице импорта, и из истории загрузок.
 *
 * @param {number} sessionId id сессии
 * @param {object|null} initialDetail уже полученный ImportSessionDetailResponse (первый запрос не нужен)
 * @param {function|null} onChange вызывается после успешного apply/refresh/discard с новым detail
 * @param {function|null} onConflict вызывается, когда сессию изменил кто-то другой
 *   (409 ALREADY_APPLIED / REJECTED); аргумент — готовое сообщение об ошибке
 */
export default function ImportSessionView({ sessionId, initialDetail = null, onChange = null, onConflict = null }) {
  const [detail, setDetail] = useState(initialDetail?.session?.id === sessionId ? initialDetail : null);
  const [loading, setLoading] = useState(detail === null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(null);
  const [downloading, setDownloading] = useState(false);
  const [staleNotice, setStaleNotice] = useState(null);

  const [rows, setRows] = useState(null);
  const [rowsLoading, setRowsLoading] = useState(false);
  const [rowsError, setRowsError] = useState(null);
  const [action, setAction] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);

  // Коды для бейджей: { CREATE: [...], UPDATE: [...] } или { UNMATCHED: [...] }.
  const [codePages, setCodePages] = useState({});

  const [editingRowId, setEditingRowId] = useState(null);
  const [rowNotice, setRowNotice] = useState(null);

  const session = detail?.session ?? null;
  const isClients = session?.importType === 'CLIENTS';
  const applied = session?.status === 'APPLIED';
  const canEdit = session?.status === 'PREVIEWED';

  // Карточка без initialDetail: один запрос при монтировании (или пока detail не появился).
  useEffect(() => {
    if (!sessionId || detail) return undefined;
    let cancelled = false;
    setLoading(true);
    setError(null);
    fetchImportSession(sessionId)
      .then((result) => {
        if (!cancelled) setDetail(result);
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
  }, [sessionId, detail]);

  // Строки: серверная пагинация + фильтр по действию; перечитываются после apply/refresh
  // (session меняет объект) — отдельный ручной перезапрос не нужен.
  useEffect(() => {
    if (!sessionId || !session || session.status === 'REJECTED') return undefined;
    let cancelled = false;
    setRowsLoading(true);
    setRowsError(null);
    fetchImportSessionRows(sessionId, { action: action || undefined, page, size })
      .then((result) => {
        if (!cancelled) setRows(result);
      })
      .catch((err) => {
        if (!cancelled) setRowsError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setRowsLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [sessionId, session, action, page, size]);

  const badgeBlocks = !session || session.status === 'REJECTED'
    ? []
    : isClients
      ? [
          { action: 'CREATE', count: session.createCount, title: applied ? 'Созданы' : 'Будут созданы' },
          { action: 'UPDATE', count: session.updateCount, title: applied ? 'Обновлены' : 'Будут обновлены' },
        ]
      : [{ action: 'UNMATCHED', count: session.unmatchedCount, title: 'Коды без клиента' }];

  // Коды бейджей: первая страница строк по каждому действию с ненулевым счётчиком.
  useEffect(() => {
    if (!sessionId || !session || session.status === 'REJECTED') return undefined;
    let cancelled = false;
    setCodePages({});
    for (const block of badgeBlocks) {
      if (!block.count) continue;
      fetchImportSessionRows(sessionId, { action: block.action, page: 0, size: CODES_PAGE_SIZE })
        .then((result) => {
          if (cancelled) return;
          const codes = result.content.map((row) => row.kcrCode).filter(Boolean);
          setCodePages((prev) => ({ ...prev, [block.action]: codes }));
        })
        .catch(() => {
          // Бейджи вспомогательные: без них таблица строк остаётся рабочей.
          if (!cancelled) setCodePages((prev) => ({ ...prev, [block.action]: [] }));
        });
    }
    return () => {
      cancelled = true;
    };
  }, [sessionId, session]); // badgeBlocks выводится из session

  const switchAction = (key) => {
    setAction(key);
    setPage(0);
  };

  const runAction = async (kind) => {
    setError(null);
    setStaleNotice(null);
    setRowNotice(null);
    setBusy(kind);
    try {
      if (kind === 'apply') {
        const nextSession = await applyImportSession(sessionId);
        const nextDetail = { stale: false, session: nextSession };
        setDetail(nextDetail);
        onChange?.(nextDetail);
      } else if (kind === 'refresh') {
        const nextDetail = await refreshImportSession(sessionId);
        setDetail(nextDetail);
        onChange?.(nextDetail);
      } else if (kind === 'discard') {
        const nextSession = await discardImportSession(sessionId);
        setRows(null);
        setAction('');
        setPage(0);
        const nextDetail = { stale: false, session: nextSession };
        setDetail(nextDetail);
        onChange?.(nextDetail);
      }
    } catch (err) {
      if (err?.code === 'IMPORT_SESSION_STALE') {
        setStaleNotice(errorMessage(err));
      } else if (err?.code === 'IMPORT_SESSION_ALREADY_APPLIED' || err?.code === 'IMPORT_SESSION_REJECTED') {
        const message = errorMessage(err);
        if (onConflict) onConflict(message);
        else setError(message);
      } else {
        setError(errorMessage(err));
      }
    } finally {
      setBusy(null);
    }
  };

  const saveRow = (values) => updateImportSessionRow(sessionId, editingRowId, session.importType, values);

  // После правки перечитываем карточку: от неё зависят счётчики и список строк.
  const rowSaved = async (updated) => {
    setEditingRowId(null);
    const reason = updated.message ? ` — ${updated.message}` : '';
    setRowNotice(`Строка №${updated.rowNo}: ${ACTION_LABELS[updated.action] ?? updated.action}${reason}`);
    try {
      const nextDetail = await fetchImportSession(sessionId);
      setDetail(nextDetail);
      onChange?.(nextDetail);
    } catch (err) {
      setError(errorMessage(err));
    }
  };

  const discardWithConfirm = () => {
    if (!window.confirm('Отменить эту загрузку? Строки и файл будут удалены, подтвердить её будет нельзя.')) return;
    runAction('discard');
  };

  const downloadFile = async () => {
    setError(null);
    setDownloading(true);
    try {
      const blob = await downloadImportSessionFile(sessionId);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = session?.fileName || 'import.xlsx';
      document.body.appendChild(link);
      link.click();
      link.remove();
      URL.revokeObjectURL(url);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setDownloading(false);
    }
  };

  if (!sessionId) return null;

  const staleMessage = staleNotice ?? errorMessage({ code: 'IMPORT_SESSION_STALE' });
  const showStale = session?.status === 'PREVIEWED' && (staleNotice !== null || detail?.stale === true);

  const meta = [importTypeLabel(session?.importType, true), formatFileSize(session?.fileSizeBytes)];
  if (session?.reportingPeriod) meta.push(`период: ${session.reportingPeriod}`);
  if (session?.snapshotDate) meta.push(`дата среза: ${formatDay(session.snapshotDate)}`);

  const people = [`Загрузил: ${session?.createdByDisplayName ?? '—'} ${formatDateTime(session?.createdAt)}`];
  if (applied) {
    people.push(`Применил: ${session.appliedByDisplayName ?? '—'} ${formatDateTime(session.appliedAt)}`);
  }
  if (session?.status === 'REJECTED') {
    people.push(`Отменил: ${session.rejectedByDisplayName ?? '—'} ${formatDateTime(session.rejectedAt)}`);
  }

  const rowTabs = session && session.status !== 'REJECTED'
    ? [
        { key: '', label: 'Все', count: session.rowsTotal },
        { key: 'CREATE', label: 'Создание', count: session.createCount },
        ...(isClients
          ? [
              { key: 'UPDATE', label: 'Обновление', count: session.updateCount },
              { key: 'UNCHANGED', label: 'Без изменений', count: session.unchangedCount },
            ]
          : [{ key: 'UNMATCHED', label: 'Без клиента', count: session.unmatchedCount }]),
        { key: 'ISSUE,SKIPPED', label: 'Проблемы', count: session.issueCount },
      ]
    : [];

  return (
    <div className="import-session">
      <ErrorBox message={error} />

      {loading && !detail && <Spinner />}

      {detail && (
        <>
          <div className="import-session-head">
            <div className="import-session-title">
              <h3>{session.fileName}</h3>
              <span className={`badge badge-import-${session.status.toLowerCase()}`}>
                {importSessionStatusLabel(session.status)}
              </span>
            </div>
            <div className="import-session-meta">{meta.join(' · ')}</div>
            <div className="import-session-meta">{people.join(' · ')}</div>
            {session.skippedSheets?.length > 0 && (
              <div className="import-session-meta">
                Пропущенные листы: {session.skippedSheets.join(', ')}
              </div>
            )}
            {session.duplicateSessionId != null && (
              <div className="import-session-meta">
                Такой файл уже загружался ранее (загрузка № {session.duplicateSessionId})
              </div>
            )}
          </div>

          {showStale && (
            <div className="import-stale" role="alert">
              <span>{staleMessage}</span>
              <button
                type="button"
                className="btn"
                disabled={busy !== null}
                onClick={() => runAction('refresh')}
              >
                {busy === 'refresh' ? 'Пересчёт…' : 'Пересчитать превью'}
              </button>
            </div>
          )}

          <div className="import-session-counters">
            <Counter value={session.rowsTotal} label="Всего строк" />
            <Counter value={session.createCount} label={applied ? 'Создано' : 'Будет создано'} />
            <Counter value={session.updateCount} label={applied ? 'Обновлено' : 'Будет обновлено'} />
            {isClients && <Counter value={session.unchangedCount} label="Без изменений" />}
            {!isClients && <Counter value={session.unmatchedCount} label="Без клиента" />}
            <Counter value={session.issueCount} label="Проблемы" />
          </div>

          <div className="import-session-actions">
            {session.status === 'PREVIEWED' && (
              <>
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={busy !== null}
                  onClick={() => runAction('apply')}
                >
                  {busy === 'apply' ? 'Подтверждение…' : 'Подтвердить'}
                </button>
                <button type="button" className="btn" disabled={busy !== null} onClick={discardWithConfirm}>
                  {busy === 'discard' ? 'Отмена…' : 'Отменить'}
                </button>
              </>
            )}
            {session.status !== 'REJECTED' && (
              <button
                type="button"
                className="btn"
                disabled={busy !== null || downloading}
                onClick={downloadFile}
              >
                {downloading ? 'Скачивание…' : 'Скачать файл'}
              </button>
            )}
          </div>

          {session.status === 'REJECTED' && (
            <p className="hint">Строки и файл удалены при отмене; остались только заголовок и счётчики.</p>
          )}

          {session.status !== 'REJECTED' && (
            <>
              {badgeBlocks.some((block) => block.count > 0) && (
                <div className="import-session-codes">
                  {badgeBlocks
                    .filter((block) => block.count > 0)
                    .map((block) => (
                      <CodesList
                        key={block.action}
                        title={block.title}
                        codes={codePages[block.action] ?? []}
                        total={block.count}
                        onShowAll={() => switchAction(block.action)}
                      />
                    ))}
                </div>
              )}

              <div className="import-session-rows">
                <Tabs items={rowTabs} active={action} onChange={switchAction} label="Фильтр строк" />
                <ErrorBox message={rowsError} />
                {rowNotice && (
                  <p className="import-row-notice" role="status">
                    {rowNotice}
                  </p>
                )}
                {rowsLoading && !rows && <Spinner />}
                {rows && rows.content.length > 0 && (
                  <div className="table-wrap">
                    <table className="table">
                      <thead>
                        <tr>
                          <th>№</th>
                          <th>Код KCR</th>
                          <th>Действие</th>
                          {isClients ? (
                            <th>Название</th>
                          ) : (
                            <>
                              <th>Всего (файл)</th>
                              <th>Всего (итог)</th>
                              <th>Не передано</th>
                            </>
                          )}
                          <th>Проблема</th>
                          {canEdit && <th>Правка</th>}
                        </tr>
                      </thead>
                      <tbody>
                        {rows.content.map((row) => (
                          <Fragment key={row.id}>
                            <tr>
                              <td>{row.rowNo}</td>
                              <td>{row.kcrCode ?? '—'}</td>
                              <td>{ACTION_LABELS[row.action] ?? row.action}</td>
                              {isClients ? (
                                <td>
                                  <span className="cell-ellipsis" title={row.organizationName ?? '—'}>
                                    {row.organizationName ?? '—'}
                                  </span>
                                </td>
                              ) : (
                                <>
                                  <td>{row.totalInFile ?? '—'}</td>
                                  <td>
                                    {row.totalResolved ?? '—'}
                                    {row.totalInFile == null && row.totalResolved != null && (
                                      <span className="muted"> (наследовано)</span>
                                    )}
                                  </td>
                                  <td>{row.notTransferred ?? '—'}</td>
                                </>
                              )}
                              <td>{problemText(row) || '—'}</td>
                              {canEdit && (
                                <td>
                                  {EDITABLE_ACTIONS.includes(row.action) && (
                                    <button
                                      type="button"
                                      className="btn"
                                      disabled={busy !== null || editingRowId !== null}
                                      onClick={() => setEditingRowId(row.id)}
                                    >
                                      Изменить
                                    </button>
                                  )}
                                </td>
                              )}
                            </tr>
                            {editingRowId === row.id && (
                              <tr className="import-row-edit-row">
                                <td className="import-row-edit-cell" colSpan={isClients ? 6 : 7}>
                                  <ImportRowEditForm
                                    type={session.importType}
                                    row={row}
                                    problem={problemText(row)}
                                    onSave={saveRow}
                                    onSaved={rowSaved}
                                    onCancel={() => setEditingRowId(null)}
                                  />
                                </td>
                              </tr>
                            )}
                          </Fragment>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
                {rows && (
                  <Pagination
                    page={rows.page}
                    size={rows.size}
                    totalElements={rows.totalElements}
                    totalPages={rows.totalPages}
                    noun="строк"
                    onPage={setPage}
                    onSize={(nextSize) => {
                      setSize(nextSize);
                      setPage(0);
                    }}
                  />
                )}
              </div>
            </>
          )}
        </>
      )}
    </div>
  );
}

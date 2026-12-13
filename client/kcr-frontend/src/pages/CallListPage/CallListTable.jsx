import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import Pagination from '../../components/Pagination/Pagination';
import { DynamicsBadge, SortableTh, StageBadge } from '../../components/ui';
import './CallListTable.css';

/**
 * Клиентская сортировка произвольных строк таблицы: sortBy === '' — исходный (серверный)
 * порядок; клик по неактивной колонке сортирует по возрастанию, повторный — меняет направление.
 */
export function useSortedRows(rows) {
  const [sortBy, setSortBy] = useState('');
  const [sortDir, setSortDir] = useState('asc');

  const toggleSort = (field) => {
    if (sortBy === field) {
      setSortDir((dir) => (dir === 'asc' ? 'desc' : 'asc'));
    } else {
      setSortBy(field);
      setSortDir('asc');
    }
  };

  const sorted = useMemo(() => {
    if (!sortBy) return rows;
    const dir = sortDir === 'asc' ? 1 : -1;
    return [...rows].sort((a, b) => {
      const va = a[sortBy];
      const vb = b[sortBy];
      // Пустые значения при возрастании идут первыми, при убывании — последними.
      const aEmpty = va === null || va === undefined || va === '';
      const bEmpty = vb === null || vb === undefined || vb === '';
      if (aEmpty && bEmpty) return 0;
      if (aEmpty) return -dir;
      if (bEmpty) return dir;
      if (typeof va === 'number' && typeof vb === 'number') return (va - vb) * dir;
      return String(va).localeCompare(String(vb), 'ru') * dir;
    });
  }, [rows, sortBy, sortDir]);

  return { sorted, sortBy, sortDir, toggleSort };
}

/**
 * Карточка с таблицей клиентов: закреплённый список и предпросмотр составления.
 * `pagination` — серверная пагинация закреплённого списка (клиенты = страница ответа,
 * { page, size, totalElements, totalPages, onPage, onSize }); без неё включается
 * клиентская пагинация по переданному массиву (предпросмотр).
 */
export default function CallListTable({
  clients,
  emptyText,
  heading,
  actions,
  user,
  onTakeClient,
  takingClientId,
  pagination,
}) {
  const { sorted, sortBy, sortDir, toggleSort } = useSortedRows(clients);

  // Пагинация на клиенте (предпросмотр): API отдаёт весь список целиком.
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  const totalPages = Math.max(1, Math.ceil(clients.length / size));

  // Смена данных, сортировки или размера страницы возвращает на первую страницу…
  useEffect(() => {
    setPage(0);
  }, [clients, sortBy, sortDir, size]);

  // …а уменьшение списка не даёт странице выйти за последнюю.
  useEffect(() => {
    setPage((current) => Math.min(current, totalPages - 1));
  }, [totalPages]);

  const columnCount = onTakeClient ? 8 : 7;
  // Серверный режим: клиенты уже страница ответа; клиентская сортировка — в её пределах.
  const pageRows = pagination ? sorted : sorted.slice(page * size, page * size + size);

  return (
    <div className="table-card">
      {(heading || actions) && (
        <div className="table-card-head">
          <h2>{heading}</h2>
          {actions}
        </div>
      )}

      <div className="table-wrap">
        <table className="table call-list-table">
          <thead>
            <tr>
              <SortableTh field="organizationName" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Клиент / ИНН
              </SortableTh>
              <SortableTh field="totalDocuments" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Всего док.
              </SortableTh>
              <SortableTh field="notTransferredDocuments" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Не передано
              </SortableTh>
              <SortableTh field="percentNotTransferred" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                % непереданных
              </SortableTh>
              <SortableTh field="dynamicsCategory" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Динамика
              </SortableTh>
              <SortableTh field="stage" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Этап работы
              </SortableTh>
              <SortableTh field="assigneeDisplayName" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                Ответственный
              </SortableTh>
              {onTakeClient && <th>Действие</th>}
            </tr>
          </thead>
          <tbody>
            {clients.length === 0 && (
              <tr>
                <td colSpan={columnCount} className="table-empty">
                  {emptyText}
                </td>
              </tr>
            )}
            {pageRows.map((client) => {
              const isAssignedToMe = client.assigneeId != null && client.assigneeId === user?.id;
              const isFree = client.assigneeId == null;

              return (
                <tr key={client.clientId}>
                  <td className="cell-wide">
                    <div className="cell-stack">
                      <Link
                        className="client-name cell-ellipsis"
                        to={`/clients/${client.clientId}`}
                        title={client.organizationName ?? client.kcrCode}
                      >
                        {client.organizationName ?? client.kcrCode}
                      </Link>
                      <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                    </div>
                  </td>
                  <td>{client.totalDocuments ?? '—'}</td>
                  <td>
                    <strong>{client.notTransferredDocuments}</strong>
                  </td>
                  <td>
                    {client.percentNotTransferred != null ? `${client.percentNotTransferred}%` : '—'}
                  </td>
                  <td>
                    <DynamicsBadge category={client.dynamicsCategory} />
                  </td>
                  <td>
                    <StageBadge stage={client.stage} />
                  </td>
                  <td>
                    {client.assigneeDisplayName ? (
                      <span className={isAssignedToMe ? 'badge badge-ok' : ''}>
                        {client.assigneeDisplayName}
                      </span>
                    ) : (
                      <span className="muted">Свободен</span>
                    )}
                  </td>
                  {onTakeClient && (
                    <td>
                      {isFree ? (
                        <button
                          type="button"
                          className="btn btn-sm btn-primary"
                          disabled={takingClientId === client.clientId}
                          onClick={() => onTakeClient(client.clientId)}
                        >
                          {takingClientId === client.clientId ? 'Берём…' : 'Взять в работу'}
                        </button>
                      ) : isAssignedToMe ? (
                        <span className="muted">В вашей работе</span>
                      ) : (
                        <span className="muted">—</span>
                      )}
                    </td>
                  )}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      <Pagination
        page={pagination ? pagination.page : page}
        size={pagination ? pagination.size : size}
        totalElements={pagination ? pagination.totalElements : clients.length}
        totalPages={pagination ? pagination.totalPages : totalPages}
        noun="клиентов"
        onPage={pagination ? pagination.onPage : setPage}
        onSize={pagination ? pagination.onSize : (newSize) => setSize(newSize)}
      />
    </div>
  );
}

import { Link, useNavigate } from 'react-router-dom';
import { clientTypeLabel } from '../../components/ui';
import { stageLabel } from '../../labels';
import { contactCaption, contactState, formatDay } from '../../utils/format';
import './ClientsTable.css';

function SortableTh({ field, sortBy, sortDir, onSort, children }) {
  const active = sortBy === field;
  return (
    <th
      className="th-sortable"
      aria-sort={active ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none'}
      onClick={() => onSort(field)}
    >
      {children}
      {active && <span className="sort-arrow">{sortDir === 'asc' ? ' ↑' : ' ↓'}</span>}
    </th>
  );
}

function KcrStatus({ client }) {
  if (client.kcrBlocked) return <span className="dot-status dot-status-danger">Заблокирован</span>;
  if (client.kcrActive === true) return <span className="dot-status dot-status-ok">Действует</span>;
  if (client.kcrActive === false) return <span className="dot-status dot-status-neutral">Не действует</span>;
  return <span className="muted">нет данных</span>;
}

export default function ClientsTable({ clients, sortBy, sortDir, onSort }) {
  const navigate = useNavigate();

  return (
    <div className="table-wrap">
      <table className="table clients-table">
        <thead>
          <tr>
            <SortableTh field="organizationName" sortBy={sortBy} sortDir={sortDir} onSort={onSort}>
              Клиент / ИНН
            </SortableTh>
            <SortableTh field="stage" sortBy={sortBy} sortDir={sortDir} onSort={onSort}>
              Этап работы
            </SortableTh>
            <th>Ответственный</th>
            <SortableTh field="nextContactAt" sortBy={sortBy} sortDir={sortDir} onSort={onSort}>
              Следующий контакт
            </SortableTh>
            <th>Статус KCR</th>
            <th aria-label="Открыть" />
          </tr>
        </thead>
        <tbody>
          {clients.length === 0 && (
            <tr>
              <td colSpan={6} className="table-empty">Ничего не найдено</td>
            </tr>
          )}
          {clients.map((client) => {
            const state = contactState(client.nextContactAt);
            const caption = contactCaption(client.nextContactAt);
            return (
              <tr
                key={client.id}
                className="clients-row"
                onClick={() => navigate(`/clients/${client.id}`)}
              >
                <td>
                  <div className="cell-stack">
                    <Link
                      className="client-name"
                      to={`/clients/${client.id}`}
                      onClick={(e) => e.stopPropagation()}
                    >
                      {client.organizationName ?? client.kcrCode}
                    </Link>
                    <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                  </div>
                </td>
                <td>
                  <div className="cell-stack">
                    <span>{stageLabel(client.stage)}</span>
                    <span className="cell-stack-sub">{clientTypeLabel(client.clientType)}</span>
                  </div>
                </td>
                <td>
                  <div className="cell-stack">
                    <span>{client.assigneeUsername ?? 'Свободен'}</span>
                    <span className="cell-stack-sub">
                      {client.assigneeUsername ? (client.manager ? `Менеджер: ${client.manager}` : 'В работе') : 'Без ответственного'}
                    </span>
                  </div>
                </td>
                <td>
                  <div className="cell-stack">
                    <span>{client.nextContactAt ? formatDay(client.nextContactAt) : '—'}</span>
                    {caption && (
                      <span className={`cell-stack-sub contact-${state}`}>{caption}</span>
                    )}
                  </div>
                </td>
                <td><KcrStatus client={client} /></td>
                <td className="cell-arrow" aria-hidden="true">→</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

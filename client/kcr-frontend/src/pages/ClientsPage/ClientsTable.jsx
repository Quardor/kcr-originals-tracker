import { Link, useNavigate } from 'react-router-dom';
import { ClientTypeBadges, SortableTh, displayedClientTypes } from '../../components/ui';
import { stageLabel } from '../../labels';
import { contactCaption, contactState, formatDay } from '../../utils/format';
import './ClientsTable.css';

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
                      className="client-name cell-ellipsis"
                      to={`/clients/${client.id}`}
                      onClick={(e) => e.stopPropagation()}
                      title={client.organizationName ?? client.kcrCode}
                    >
                      {client.organizationName ?? client.kcrCode}
                    </Link>
                    <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                  </div>
                </td>
                <td>
                  <div className="cell-stack">
                    <span>{stageLabel(client.stage)}</span>
                    <ClientTypeBadges types={displayedClientTypes(client)} />
                  </div>
                </td>
                <td>
                  <div className="cell-stack">
                    <span>{client.assigneeDisplayName ?? 'Свободен'}</span>
                    <span className="cell-stack-sub">
                      {client.assigneeDisplayName ? (client.manager ? `Менеджер: ${client.manager}` : 'В работе') : 'Без ответственного'}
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

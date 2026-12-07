import { Fragment, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  countClientsInWork,
  createUser,
  releaseClient,
  releaseClientsByUser,
} from '../../api/admin';
import { fetchClients } from '../../api/clients';
import { fetchUsers } from '../../api/claims';
import { errorMessage } from '../../api/errors';
import { roleLabel } from '../../utils/format';
import { ErrorBox, PageHeader, Spinner } from '../../components/ui';
import './AdminPage.css';

const ROLE_OPTIONS = [
  { value: 'OPERATOR', label: 'Оператор' },
  { value: 'ADMIN', label: 'Администратор' },
];

const EMPTY_FORM = { username: '', displayName: '', password: '', email: '', role: 'OPERATOR' };

// Ограничение выгрузки клиентов раскрытого пользователя: размер страницы бэкенда.
const CLIENTS_PAGE_SIZE = 100;

/** Проверка полей создания пользователя по контракту API; null — ошибок нет. */
function validateForm(form) {
  const username = form.username.trim().length;
  const displayName = form.displayName.trim().length;
  if (username < 3 || username > 50) return 'Логин — от 3 до 50 символов';
  if (displayName < 1 || displayName > 100) return 'Отображаемое имя — от 1 до 100 символов';
  if (form.password.length < 8 || form.password.length > 100) return 'Пароль — от 8 до 100 символов';
  return null;
}

function RoleBadge({ role }) {
  return (
    <span className={`badge ${role === 'ADMIN' ? 'badge-ok' : 'badge-role-operator'}`}>
      {roleLabel(role)}
    </span>
  );
}

/** Название клиента в списках и подтверждениях: организация или код KCR. */
function clientTitle(client) {
  return client.organizationName ?? client.kcrCode;
}

export default function AdminPage() {
  const [users, setUsers] = useState(null);
  const [counts, setCounts] = useState({});
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(null);

  const [form, setForm] = useState(EMPTY_FORM);
  const [formError, setFormError] = useState(null);
  const [formSuccess, setFormSuccess] = useState(null);
  const [creating, setCreating] = useState(false);

  const [releasingId, setReleasingId] = useState(null);
  const [releaseSuccess, setReleaseSuccess] = useState(null);
  const [releaseError, setReleaseError] = useState(null);

  // Раскрытые пользователи (множество id) и состояние списков их клиентов.
  const [expandedIds, setExpandedIds] = useState(() => new Set());
  const [userClients, setUserClients] = useState({});
  const [releasingClientId, setReleasingClientId] = useState(null);

  const loadCounts = async (list) => {
    const nextCounts = await Promise.all(
      list.map(async (u) => [u.id, await countClientsInWork(u.id)])
    );
    setCounts(Object.fromEntries(nextCounts));
  };

  const refreshUsers = async () => {
    const list = await fetchUsers();
    setUsers(list);
    await loadCounts(list);
  };

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setLoadError(null);
    refreshUsers()
      .catch((err) => {
        if (!cancelled) setLoadError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  const changeForm = (field) => (event) => {
    setForm((current) => ({ ...current, [field]: event.target.value }));
    setFormSuccess(null);
  };

  const submitCreate = async (event) => {
    event.preventDefault();
    setFormError(null);
    setFormSuccess(null);

    const validationError = validateForm(form);
    if (validationError) {
      setFormError(validationError);
      return;
    }

    setCreating(true);
    try {
      const body = { username: form.username.trim(), displayName: form.displayName.trim(), password: form.password, role: form.role };
      if (form.email.trim()) body.email = form.email.trim();
      await createUser(body);
      setForm(EMPTY_FORM);
      setFormSuccess('Пользователь создан');
      await refreshUsers();
    } catch (err) {
      setFormError(errorMessage(err));
    } finally {
      setCreating(false);
    }
  };

  /** Ленивая загрузка клиентов пользователя для раскрытой строки. */
  const loadUserClients = async (userId) => {
    setUserClients((current) => ({ ...current, [userId]: { status: 'loading' } }));
    try {
      const page = await fetchClients({ assigneeId: userId, page: 0, size: CLIENTS_PAGE_SIZE });
      setUserClients((current) => ({
        ...current,
        [userId]: {
          status: 'ready',
          clients: page?.content ?? [],
          totalElements: page?.totalElements ?? (page?.content?.length ?? 0),
        },
      }));
    } catch (err) {
      setUserClients((current) => ({
        ...current,
        [userId]: { status: 'error', message: errorMessage(err) },
      }));
    }
  };

  const toggleExpanded = (user) => {
    const willExpand = !expandedIds.has(user.id);
    setExpandedIds((current) => {
      const next = new Set(current);
      if (willExpand) next.add(user.id);
      else next.delete(user.id);
      return next;
    });
    // Первый клик — ленивая загрузка; после ошибки повторная загрузка при новом раскрытии.
    if (willExpand) {
      const entry = userClients[user.id];
      if (!entry || entry.status === 'error') loadUserClients(user.id);
    }
  };

  const handleRelease = async (user) => {
    setReleaseError(null);
    setReleaseSuccess(null);
    const inWork = counts[user.id] ?? 0;
    if (!window.confirm(`Освободить всех клиентов пользователя «${user.displayName}»? Сейчас в работе: ${inWork}.`)) {
      return;
    }
    setReleasingId(user.id);
    try {
      const result = await releaseClientsByUser(user.id);
      setReleaseSuccess(`Освобождено клиентов: ${result.releasedCount}`);
      await refreshUsers();
      // Раскрытые списки больше не актуальны — перезагружаем их.
      for (const id of expandedIds) loadUserClients(id);
    } catch (err) {
      setReleaseError(errorMessage(err));
    } finally {
      setReleasingId(null);
    }
  };

  /** Освобождение одного клиента из раскрытого списка (админ). */
  const handleReleaseClient = async (user, client) => {
    setReleaseError(null);
    setReleaseSuccess(null);
    const title = clientTitle(client);
    if (!window.confirm(`Освободить клиента «${title}» у пользователя «${user.displayName}»?`)) {
      return;
    }
    setReleasingClientId(client.id);
    try {
      await releaseClient(client.id);
      setUserClients((current) => {
        const entry = current[user.id];
        if (!entry || entry.status !== 'ready') return current;
        return {
          ...current,
          [user.id]: {
            ...entry,
            clients: entry.clients.filter((item) => item.id !== client.id),
            totalElements: Math.max(0, (entry.totalElements ?? 0) - 1),
          },
        };
      });
      setReleaseSuccess(`Клиент «${title}» освобождён`);
      // Обновляем счётчики: у этого пользователя и у всех остальных раскрытых тоже.
      await loadCounts(users);
    } catch (err) {
      setReleaseError(errorMessage(err));
    } finally {
      setReleasingClientId(null);
    }
  };

  if (loading) {
    return (
      <div className="page">
        <PageHeader title="Администрирование" subtitle="Пользователи и их клиенты" />
        <Spinner />
      </div>
    );
  }

  if (loadError) {
    return (
      <div className="page">
        <PageHeader title="Администрирование" subtitle="Пользователи и их клиенты" />
        <ErrorBox message={loadError} />
      </div>
    );
  }

  return (
    <div className="page">
      <PageHeader title="Администрирование" subtitle="Пользователи и их клиенты" />

      <section className="card">
        <h2>Новый пользователь</h2>
        {formSuccess && (
          <div className="success-box" role="status">{formSuccess}</div>
        )}
        {formError && <ErrorBox message={formError} />}
        <form onSubmit={submitCreate} noValidate>
          <div className="form-grid admin-create-grid">
            <label className="field">
              <span>Логин <span className="required">*</span></span>
              <input
                value={form.username}
                onChange={changeForm('username')}
                autoComplete="off"
              />
            </label>
            <label className="field">
              <span>Отображаемое имя <span className="required">*</span></span>
              <input
                value={form.displayName}
                onChange={changeForm('displayName')}
                autoComplete="off"
              />
            </label>
            <label className="field">
              <span>Пароль <span className="required">*</span></span>
              <input
                type="password"
                value={form.password}
                onChange={changeForm('password')}
                autoComplete="new-password"
              />
            </label>
            <label className="field">
              <span>Email (необязательно)</span>
              <input
                type="email"
                value={form.email}
                onChange={changeForm('email')}
                autoComplete="off"
              />
            </label>
            <label className="field">
              <span>Роль</span>
              <select value={form.role} onChange={changeForm('role')}>
                {ROLE_OPTIONS.map((option) => (
                  <option key={option.value} value={option.value}>{option.label}</option>
                ))}
              </select>
            </label>
          </div>
          <div className="form-actions">
            <button type="submit" className="btn btn-primary" disabled={creating}>
              {creating ? 'Создаём…' : 'Создать пользователя'}
            </button>
          </div>
        </form>
      </section>

      <section className="card">
        <h2>Пользователи</h2>
        {releaseSuccess && (
          <div className="success-box" role="status">{releaseSuccess}</div>
        )}
        {releaseError && <ErrorBox message={releaseError} />}
        <div className="table-wrap">
          <table className="table admin-users-table">
            <thead>
              <tr>
                <th aria-label="Раскрыть" />
                <th>Логин</th>
                <th>Отображаемое имя</th>
                <th>Роль</th>
                <th>В работе</th>
                <th aria-label="Действие" />
              </tr>
            </thead>
            <tbody>
              {users.length === 0 && (
                <tr>
                  <td colSpan={6} className="table-empty">Пользователей нет</td>
                </tr>
              )}
              {users.map((user) => {
                const isExpanded = expandedIds.has(user.id);
                const entry = userClients[user.id];
                return (
                  <Fragment key={user.id}>
                    <tr
                      className={isExpanded ? 'admin-user-row admin-user-row-open' : 'admin-user-row'}
                      onClick={() => toggleExpanded(user)}
                    >
                      <td className="admin-caret-cell">
                        <button
                          type="button"
                          className="admin-caret"
                          aria-expanded={isExpanded}
                          aria-label={isExpanded
                            ? `Скрыть клиентов пользователя ${user.displayName}`
                            : `Показать клиентов пользователя ${user.displayName}`}
                          onClick={(event) => {
                            event.stopPropagation();
                            toggleExpanded(user);
                          }}
                        >
                          {isExpanded ? '▾' : '▸'}
                        </button>
                      </td>
                      <td>{user.username}</td>
                      <td>{user.displayName}</td>
                      <td><RoleBadge role={user.role} /></td>
                      <td>{counts[user.id] ?? '…'}</td>
                      <td className="admin-users-action">
                        <button
                          type="button"
                          className="btn btn-sm btn-ghost"
                          disabled={releasingId === user.id}
                          onClick={(event) => {
                            event.stopPropagation();
                            handleRelease(user);
                          }}
                        >
                          {releasingId === user.id ? 'Освобождаем…' : `Освободить (${counts[user.id] ?? 0})`}
                        </button>
                      </td>
                    </tr>
                    {isExpanded && (
                      <tr className="admin-expanded-row">
                        <td colSpan={6}>
                          <div className="admin-clients-list">
                            {(!entry || entry.status === 'loading') && <Spinner label="Загружаем клиентов…" />}
                            {entry?.status === 'error' && <ErrorBox message={entry.message} />}
                            {entry?.status === 'ready' && entry.clients.length === 0 && (
                              <div className="table-empty admin-clients-empty">Нет клиентов в работе</div>
                            )}
                            {entry?.status === 'ready' && entry.clients.map((client) => (
                              <div key={client.id} className="admin-client-row">
                                <div className="cell-stack">
                                  <Link
                                    className="client-name"
                                    to={`/clients/${client.id}`}
                                    onClick={(event) => event.stopPropagation()}
                                    title={clientTitle(client)}
                                  >
                                    {clientTitle(client)}
                                  </Link>
                                  <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                                </div>
                                <button
                                  type="button"
                                  className="btn btn-sm btn-ghost"
                                  disabled={releasingClientId === client.id}
                                  onClick={(event) => {
                                    event.stopPropagation();
                                    handleReleaseClient(user, client);
                                  }}
                                >
                                  {releasingClientId === client.id ? 'Освобождаем…' : 'Освободить'}
                                </button>
                              </div>
                            ))}
                          </div>
                          {entry?.status === 'ready' && entry.totalElements > CLIENTS_PAGE_SIZE && (
                            <div className="muted admin-clients-note">
                              Показаны первые {CLIENTS_PAGE_SIZE} из {entry.totalElements}
                            </div>
                          )}
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}

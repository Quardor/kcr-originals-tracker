import { apiFetch } from './client';

function buildQuery(params) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === null || value === undefined || value === '') continue;
    query.append(key, String(value));
  }
  const qs = query.toString();
  return qs ? `?${qs}` : '';
}

/** Создание пользователя администратором: { username, password, displayName, email?, role } → UserResponse. */
export function createUser(body) {
  return apiFetch('/users', { method: 'POST', body });
}

/** Освободить всех клиентов, взятых пользователем: { userId } → { userId, releasedCount }. */
export function releaseClientsByUser(userId) {
  return apiFetch('/clients/release-by-user', { method: 'POST', body: { userId } });
}

/** Освободить одного клиента (админ): PATCH /clients/{id}/assignment, тело { assigneeId: null } → ClientResponse. */
export function releaseClient(clientId) {
  return apiFetch(`/clients/${clientId}/assignment`, { method: 'PATCH', body: { assigneeId: null } });
}

/**
 * Сколько клиентов пользователя сейчас в работе: страница размера 1,
 * нужен только totalElements из ответа реестра.
 */
export async function countClientsInWork(userId) {
  const page = await apiFetch(`/clients${buildQuery({ assigneeId: userId, page: 0, size: 1 })}`);
  return page?.totalElements ?? 0;
}

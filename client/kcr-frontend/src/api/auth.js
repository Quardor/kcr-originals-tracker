import { apiFetch } from './client';

/** Вход: { accessToken, refreshToken } */
export function login(username, password) {
  return apiFetch('/auth/login', { method: 'POST', body: { username, password }, auth: false });
}

/** Выход — отзыв всех refresh-токенов пользователя, 204 */
export function logout() {
  return apiFetch('/auth/logout', { method: 'POST' });
}

import { apiFetch } from './client';

/** UC-6: отправка проверенного письма клиенту — только бэкенд и только после подтверждения. */
export function sendLetter(clientId, payload) {
  return apiFetch(`/clients/${clientId}/letters/send`, { method: 'POST', body: payload });
}

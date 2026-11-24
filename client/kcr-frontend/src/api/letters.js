import { apiFetch } from './client';

/**
 * UC-6 (следующий этап): отправка проверенного и отредактированного письма
 * клиенту. Живёт в бэкенде: SMTP или заглушка Mailpit, подтверждение обязательно,
 * факт отправки фиксируется событием LETTER_SENT в истории клиента.
 */
export function sendLetter(clientId, payload) {
  return apiFetch(`/clients/${clientId}/letters/send`, { method: 'POST', body: payload });
}

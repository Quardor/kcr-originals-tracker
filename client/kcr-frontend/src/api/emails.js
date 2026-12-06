import { apiFetch } from './client';

/**
 * Справочник шаблонов писем и настроек по умолчанию.
 * @returns {Promise<{templates: Array<{code: string, name: string, subject: string,
 *   extras: Array<{key: string, label: string, required: boolean}>}>,
 *   defaults: {doxiUrl: string, instructionUrl: string, courierAddress: string, postAddress: string}}>}
 *   subject — сырой шаблон с {{плейсхолдерами}} (подстановку для показа делает фронтенд).
 */
export function fetchEmailTemplates() {
  return apiFetch('/email-templates');
}

/** Последние 20 черновиков писем клиента, новые раньше. @returns {Promise<Array>} EmailDraftResponse[] */
export function fetchClientEmailDrafts(clientId) {
  return apiFetch(`/clients/${clientId}/emails/drafts`);
}

/**
 * Составить черновик письма: ИИ заполняет шаблон, черновик сохраняется со статусом PENDING.
 * @param {string|number} clientId
 * @param {object} payload { templateCode, recipientEmail, extras: {ключ: значение} }
 * @returns {Promise<object>} EmailDraftResponse (status PENDING)
 */
export function createEmailDraft(clientId, payload) {
  return apiFetch(`/clients/${clientId}/emails/drafts`, { method: 'POST', body: payload });
}

/**
 * Отправить черновик письмом по SMTP (PENDING → SENT; повторная отправка — 409).
 * @param {string|number} clientId
 * @param {string|number} draftId
 * @returns {Promise<object>} EmailDraftResponse (status SENT, заполнено sentAt)
 */
export function sendEmailDraft(clientId, draftId) {
  return apiFetch(`/clients/${clientId}/emails/drafts/${draftId}/send`, { method: 'POST' });
}

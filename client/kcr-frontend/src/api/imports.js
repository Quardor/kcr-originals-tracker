import { apiFetch } from './client';

// Как в clients.js: пустые параметры не попадают в query-строку.
function buildQuery(params) {
  const query = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === null || value === undefined || value === '') continue;
    query.append(key, String(value));
  }
  const qs = query.toString();
  return qs ? `?${qs}` : '';
}

// snapshotDate и reportingPeriod — @RequestParam бэкенда: multipart-запрос передаёт их
// query-строкой; URLSearchParams корректно кодирует кириллицу и пробелы.
function withSnapshotParams(path, snapshotDate, reportingPeriod) {
  const params = new URLSearchParams({ snapshotDate, reportingPeriod });
  return `${path}?${params.toString()}`;
}

function fileForm(file) {
  const form = new FormData();
  form.append('file', file);
  return form;
}

/**
 * Предпросмотр импорта клиентов: разбирает файл и создаёт сессию загрузки.
 * @returns {Promise<{stale: boolean, session: object}>} ImportSessionDetailResponse
 */
export function previewClientsImport(file) {
  return apiFetch('/import/clients/preview', { method: 'POST', formData: fileForm(file) });
}

/**
 * Предпросмотр импорта срезов: разбирает файл и создаёт сессию загрузки;
 * snapshotDate — ISO yyyy-mm-dd, reportingPeriod — отчётный период, введённый администратором.
 * @returns {Promise<{stale: boolean, session: object}>} ImportSessionDetailResponse
 */
export function previewSnapshotsImport(file, snapshotDate, reportingPeriod) {
  return apiFetch(withSnapshotParams('/import/snapshots/preview', snapshotDate, reportingPeriod), {
    method: 'POST',
    formData: fileForm(file),
  });
}

/**
 * Страница списка загрузок (новые первыми).
 * @param {object} params status (PREVIEWED|APPLIED|REJECTED), mine (true — загруженные мной),
 *   page (>=0), size
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export function fetchImportSessions({ status, mine, page, size } = {}) {
  return apiFetch(`/import/sessions${buildQuery({ status, mine, page, size })}`);
}

/** Карточка загрузки: { stale, session }; stale — классификация разошлась с текущей базой. */
export function fetchImportSession(id) {
  return apiFetch(`/import/sessions/${id}`);
}

/**
 * Страница строк загрузки, упорядоченных по row_no.
 * @param {object} params action (список через запятую: CREATE,UPDATE,UNCHANGED,UNMATCHED,ISSUE,SKIPPED),
 *   page, size
 */
export function fetchImportSessionRows(id, { action, page, size } = {}) {
  return apiFetch(`/import/sessions/${id}/rows${buildQuery({ action, page, size })}`);
}

/**
 * Правка проблемной строки загрузки (ISSUE/SKIPPED/UNMATCHED, только PREVIEWED):
 * заменяет команду строки и возвращает строку с новой классификацией.
 */
export function updateImportSessionRow(id, rowId, type, values) {
  const kind = type === 'SNAPSHOTS' ? 'snapshot' : 'client';
  return apiFetch(`/import/sessions/${id}/rows/${rowId}/${kind}`, {
    method: 'PUT',
    body: values,
  });
}

/** Подтверждение загрузки: применяет сохранённые строки, возвращает применённую сессию. */
export function applyImportSession(id) {
  return apiFetch(`/import/sessions/${id}/apply`, { method: 'POST' });
}

/** Пересчёт превью по текущей базе: возвращает ImportSessionDetailResponse. */
export function refreshImportSession(id) {
  return apiFetch(`/import/sessions/${id}/refresh`, { method: 'POST' });
}

/** Отзыв загрузки (только PREVIEWED): возвращает сессию со статусом REJECTED. */
export function discardImportSession(id) {
  return apiFetch(`/import/sessions/${id}/discard`, { method: 'POST' });
}

/** Скачивание сохранённого файла загрузки как Blob. */
export function downloadImportSessionFile(id) {
  return apiFetch(`/import/sessions/${id}/file`, { responseType: 'blob' });
}

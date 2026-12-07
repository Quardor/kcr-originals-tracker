/** Форматирование дат и имён для интерфейса. nextContactAt и прочие «сроки» приходят как YYYY-MM-DD. */

const MONTHS_GENITIVE = [
  'января', 'февраля', 'марта', 'апреля', 'мая', 'июня',
  'июля', 'августа', 'сентября', 'октября', 'ноября', 'декабря',
];

/** Разбор YYYY-MM-DD (или ISO-времени) в локальную дату без сдвига часового пояса. */
export function parseDate(value) {
  if (!value) return null;
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(value));
  if (match) return new Date(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  const date = new Date(value); // ISO с временем — в локальной зоне пользователя
  return Number.isNaN(date.getTime()) ? null : date;
}

function startOfToday() {
  const now = new Date();
  return new Date(now.getFullYear(), now.getMonth(), now.getDate());
}

/** «18 ноября»; с годом, если он не текущий. */
export function formatDay(value) {
  const date = parseDate(value);
  if (!date) return value ?? '—';
  const base = `${date.getDate()} ${MONTHS_GENITIVE[date.getMonth()]}`;
  return date.getFullYear() === new Date().getFullYear() ? base : `${base} ${date.getFullYear()}`;
}

/** «Среда, 18 ноября 2026». */
export function formatFullDate(date = new Date()) {
  const weekday = date.toLocaleDateString('ru-RU', { weekday: 'long' });
  return `${weekday[0].toUpperCase()}${weekday.slice(1)}, ${date.getDate()} ${MONTHS_GENITIVE[date.getMonth()]} ${date.getFullYear()}`;
}

/** Состояние срока следующего контакта: 'overdue' | 'today' | 'future' | 'none'. */
export function contactState(value) {
  const date = parseDate(value);
  if (!date) return 'none';
  const today = startOfToday().getTime();
  if (date.getTime() < today) return 'overdue';
  if (date.getTime() === today) return 'today';
  return 'future';
}

/** Подпись под датой следующего контакта: «Сегодня», «Просрочен» или пусто. */
export function contactCaption(value) {
  switch (contactState(value)) {
    case 'overdue':
      return 'Просрочен';
    case 'today':
      return 'Сегодня';
    case 'future':
      return '';
    default:
      return 'Не назначен';
  }
}

export function formatPercent(value) {
  if (value === null || value === undefined) return '—';
  return `${Number.isInteger(value) ? value : Math.round(value * 10) / 10}%`;
}

/** Размер файла: «512 Б», «12.3 КБ» или «1.5 МБ»; нет значения — «—». */
export function formatFileSize(bytes) {
  if (bytes == null) return '—';
  if (bytes < 1024) return `${bytes} Б`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} КБ`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} МБ`;
}

export function initials(name) {
  if (!name) return '?';
  const parts = String(name).trim().split(/[\s._-]+/).filter(Boolean);
  return (parts.length > 1 ? parts[0][0] + parts[1][0] : String(name).slice(0, 2)).toUpperCase();
}

export function roleLabel(role) {
  return role === 'ADMIN' ? 'Администратор' : 'Оператор';
}

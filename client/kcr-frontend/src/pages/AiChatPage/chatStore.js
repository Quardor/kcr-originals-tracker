/**
 * Локальное хранилище чата с AI-помощником (UC-1). История диалога и текущий
 * conversation_id живут в localStorage пользователя (префикс kcr., как и у токенов
 * в api/client.js): переписка переживает смену вкладки (размонтирование страницы) и
 * переподключение WebSocket — kcr-ml ведёт реестр сессий по (user, conversation_id),
 * поэтому после reconnect диалог продолжается в той же сессии.
 *
 * Все обращения к localStorage — в try/catch: при недоступном хранилище (приватный
 * режим, исчерпанная квота) модуль тихо деградирует в память процесса.
 */

const HISTORY_KEY_PREFIX = 'kcr.aiChat.history:';
const CONVERSATION_KEY_PREFIX = 'kcr.aiChat.conversation:';
const MAX_HISTORY = 40;
// Контракт с kcr-ml: строка 1–64 символа [A-Za-z0-9_-].
const CONVERSATION_ID_PATTERN = /^[A-Za-z0-9_-]{1,64}$/;

// Тихий fallback на случай сбоев localStorage.
const memoryStore = new Map();

function readRaw(key) {
  try {
    return localStorage.getItem(key);
  } catch {
    return memoryStore.get(key) ?? null;
  }
}

function writeRaw(key, value) {
  memoryStore.set(key, value);
  try {
    localStorage.setItem(key, value);
  } catch {
    // тихий fallback: значение уже сохранено в памяти процесса
  }
}

function removeRaw(key) {
  memoryStore.delete(key);
  try {
    localStorage.removeItem(key);
  } catch {
    // игнорируем — в памяти записи уже нет
  }
}

function newConversationId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID(); // 36 символов с дефисами — подходит под [A-Za-z0-9_-]{1,64}
  }
  // Резерв для сред без crypto.randomUUID (старые браузеры).
  return `chat-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

/** В хранилище уходит только отображаемое: status стриминга/инструментов не сохраняем. */
function persistable(message) {
  return {
    id: message.id,
    role: message.role,
    text: typeof message.text === 'string' ? message.text : '',
    table: message.table ?? null,
  };
}

/** Максимум MAX_HISTORY последних записей. */
function trimmed(messages) {
  return (Array.isArray(messages) ? messages : [])
    .filter((message) => message && (message.role === 'user' || message.role === 'assistant'))
    .slice(-MAX_HISTORY)
    .map(persistable);
}

/** История пользователя: [] если записи нет или она повреждена. */
export function load(userId) {
  if (userId == null) return [];
  const raw = readRaw(HISTORY_KEY_PREFIX + userId);
  if (!raw) return [];
  try {
    const parsed = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return trimmed(parsed);
  } catch {
    return [];
  }
}

/** Сохранить историю: последние 40 записей без status. */
export function save(userId, messages) {
  if (userId == null) return;
  writeRaw(HISTORY_KEY_PREFIX + userId, JSON.stringify(trimmed(messages)));
}

/**
 * conversation_id текущей сессии (уходит в каждом кадре user_message). Создаёт и
 * сохраняет новый, если записи нет или она не подходит под контракт с kcr-ml.
 */
export function getConversationId(userId) {
  if (userId == null) return newConversationId();
  const key = CONVERSATION_KEY_PREFIX + userId;
  const existing = readRaw(key);
  if (existing && CONVERSATION_ID_PATTERN.test(existing)) return existing;
  const created = newConversationId();
  writeRaw(key, created);
  return created;
}

/** «Новый чат»: стереть историю и начать новую сессию с другим conversation_id. */
export function resetConversation(userId) {
  if (userId != null) removeRaw(HISTORY_KEY_PREFIX + userId);
  if (userId == null) return newConversationId();
  const created = newConversationId();
  writeRaw(CONVERSATION_KEY_PREFIX + userId, created);
  return created;
}

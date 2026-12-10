import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import AiChatPage from '@repo/pages/AiChatPage/AiChatPage.jsx';
import * as chatStore from '@repo/pages/AiChatPage/chatStore.js';

// Сетевой слой чата мокаем целиком: AiChatPage берёт из api/ai только openChatSocket.
const aiApi = vi.hoisted(() => ({ openChatSocket: vi.fn() }));
vi.mock('@repo/api/ai', () => aiApi);

// WebSocket в jsdom застабиваем: управляемый двой, кадры сервера подаём через receive().
const sockets = [];
class MockWebSocket {
  static CONNECTING = 0;
  static OPEN = 1;
  static CLOSING = 2;
  static CLOSED = 3;

  constructor(url) {
    this.url = url;
    this.readyState = MockWebSocket.CONNECTING;
    this.onopen = null;
    this.onmessage = null;
    this.onclose = null;
    this.sent = [];
    sockets.push(this);
  }

  open() {
    this.readyState = MockWebSocket.OPEN;
    if (this.onopen) this.onopen({ type: 'open' });
  }

  send(data) {
    this.sent.push(JSON.parse(data));
  }

  close(code) {
    this.readyState = MockWebSocket.CLOSED;
    if (this.onclose) this.onclose({ code: code ?? 1006 });
  }

  // входящий кадр сервера
  receive(frame) {
    if (this.onmessage) this.onmessage({ data: JSON.stringify(frame) });
  }
}

const TABLE = { title: 'Клиенты к обзвону', columns: ['Клиент'], rows: [['ООО Ромашка']] };

// access-токен с claims.sub = 1 → decodeUser даёт user.id = 1 → ключи kcr.aiChat.*:1
function token(sub = 1) {
  const payload = btoa(JSON.stringify({ sub, preferred_username: 'operator', roles: 'OPERATOR' }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
}

async function renderChat() {
  render(
    <AuthProvider>
      <AiChatPage />
    </AuthProvider>
  );
  // openChatSocket резолвится микрозадачей — даём connect() назначить обработчики,
  // прежде чем открывать сокет.
  await act(async () => {});
  expect(sockets.length).toBe(1);
  act(() => sockets[0].open());
  await screen.findByText('на связи');
  return sockets[0];
}

async function sendUser(text) {
  fireEvent.change(screen.getByPlaceholderText(/Спросите о клиентах/), { target: { value: text } });
  fireEvent.click(screen.getByRole('button', { name: 'Отправить' }));
}

function storedHistory() {
  const raw = localStorage.getItem('kcr.aiChat.history:1');
  return raw ? JSON.parse(raw) : null;
}

beforeEach(() => {
  localStorage.clear();
  sockets.length = 0;
  localStorage.setItem('kcr.accessToken', token());
  aiApi.openChatSocket.mockImplementation(() => Promise.resolve(new MockWebSocket('ws://backend/api/v1/ai/chat')));
  vi.stubGlobal('WebSocket', MockWebSocket);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe('AiChatPage: история чата в chatStore (localStorage)', () => {
  it('hydrate: при монтировании подтягивается история из localStorage', async () => {
    localStorage.setItem('kcr.aiChat.history:1', JSON.stringify([
      { id: 101, role: 'user', text: 'Вопрос из хранилища', table: null },
      { id: 102, role: 'assistant', text: 'Ответ из хранилища', table: null },
    ]));

    await renderChat();

    expect(screen.getByText('Вопрос из хранилища')).toBeTruthy();
    expect(screen.getByText('Ответ из хранилища')).toBeTruthy();
    expect(screen.getByText('Вы')).toBeTruthy();
    expect(screen.getByText('AI-помощник')).toBeTruthy();
    // история есть — пустое состояние с примерами не показывается
    expect(screen.queryByText('Задайте вопрос по данным — например:')).toBeNull();
    // conversation_id сессии создан при отсутствии
    expect(localStorage.getItem('kcr.aiChat.conversation:1')).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
  });

  it('conversation_id присутствует в исходящем кадре user_message', async () => {
    const ws = await renderChat();

    await sendUser('Покажи клиентов к обзвону');

    expect(ws.sent).toHaveLength(1);
    const frame = ws.sent[0];
    expect(frame.type).toBe('user_message');
    expect(frame.content).toBe('Покажи клиентов к обзвону');
    // контракт с kcr-ml: строка 1–64 символа [A-Za-z0-9_-], та же, что в хранилище
    expect(frame.conversation_id).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
    expect(frame.conversation_id).toBe(localStorage.getItem('kcr.aiChat.conversation:1'));
  });

  it('reconnect НЕ чистит сообщения: переписка переживает переподключение', async () => {
    const ws = await renderChat();

    await sendUser('Вопрос до разрыва');
    act(() => ws.receive({ type: 'assistant_delta', content: 'Ответ до разрыва' }));
    await screen.findByText('Ответ до разрыва');
    act(() => ws.receive({ type: 'assistant_done' }));

    // соединение упало (код не 1000) — появляется «Переподключиться»
    act(() => ws.close(1006));
    await screen.findByRole('button', { name: 'Переподключиться' });
    expect(screen.getByText('Вопрос до разрыва')).toBeTruthy();
    expect(screen.getByText('Ответ до разрыва')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Переподключиться' }));
    await waitFor(() => expect(sockets.length).toBe(2));
    await act(async () => {}); // обработчики нового сокета назначены
    act(() => sockets[1].open());
    await screen.findByText('на связи');

    // после переподключения переписка на месте
    expect(screen.getByText('Вопрос до разрыва')).toBeTruthy();
    expect(screen.getByText('Ответ до разрыва')).toBeTruthy();
    // и conversation_id не менялся — kcr-ml продолжит ту же сессию
    expect(localStorage.getItem('kcr.aiChat.conversation:1')).toBeTruthy();
  });

  it('«Новый чат» чистит сообщения и меняет conversation_id, живой сокет не рвётся', async () => {
    const ws = await renderChat();

    await sendUser('Старый вопрос');
    act(() => ws.receive({ type: 'assistant_delta', content: 'Старый ответ' }));
    await screen.findByText('Старый ответ');
    act(() => ws.receive({ type: 'assistant_done' }));
    await waitFor(() => expect(storedHistory()).not.toBeNull());

    const beforeId = localStorage.getItem('kcr.aiChat.conversation:1');
    fireEvent.click(screen.getByRole('button', { name: 'Новый чат' }));

    // локальный state очищен
    expect(screen.queryByText('Старый вопрос')).toBeNull();
    expect(screen.queryByText('Старый ответ')).toBeNull();
    expect(screen.getByText('Задайте вопрос по данным — например:')).toBeTruthy();
    // chatStore очищен: истории нет, conversation_id новый
    expect(localStorage.getItem('kcr.aiChat.history:1')).toBeNull();
    const afterId = localStorage.getItem('kcr.aiChat.conversation:1');
    expect(afterId).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
    expect(afterId).not.toBe(beforeId);

    // соединение живо: следующий user_message унесёт новый conversation_id
    await sendUser('Вопрос после сброса');
    expect(ws.sent).toHaveLength(2);
    expect(ws.sent[1].conversation_id).toBe(afterId);
  });

  it('persist в localStorage после assistant_done: последние записи без status, delta не сохраняет', async () => {
    const ws = await renderChat();

    await sendUser('Сводка по клиентам');
    // user-сообщение сохраняется сразу после добавления
    await waitFor(() => expect(storedHistory()).not.toBeNull());
    expect(storedHistory()).toHaveLength(1);
    expect(storedHistory()[0].role).toBe('user');
    expect(storedHistory()[0].text).toBe('Сводка по клиентам');

    // assistant_delta НЕ триггерит persist
    act(() => ws.receive({ type: 'assistant_delta', content: 'Считаю ' }));
    await screen.findByText('Считаю');
    expect(storedHistory()).toHaveLength(1);

    act(() => ws.receive({ type: 'assistant_delta', content: 'строки' }));
    act(() => ws.receive({ type: 'data', title: TABLE.title, columns: TABLE.columns, rows: TABLE.rows }));
    act(() => ws.receive({ type: 'tool_status', tool: 'sql' }));
    act(() => ws.receive({ type: 'assistant_done' }));

    await screen.findByText('Считаю строки');
    await waitFor(() => expect(storedHistory()).toHaveLength(2));

    const stored = storedHistory();
    expect(stored[0]).toEqual({ id: expect.any(Number), role: 'user', text: 'Сводка по клиентам', table: null });
    expect(stored[1].role).toBe('assistant');
    expect(stored[1].text).toBe('Считаю строки');
    expect(stored[1].table).toEqual(TABLE);
    // в хранилище только {id, role, text, table} — status стриминга/инструментов не пишется
    expect(stored[1]).not.toHaveProperty('status');
    expect(Object.keys(stored[1]).sort()).toEqual(['id', 'role', 'table', 'text']);
  });

  it('persist после error-кадра: error завершает ход, user-сообщение и частичный ответ в хранилище', async () => {
    const ws = await renderChat();

    await sendUser('Вопрос перед сбоем');
    await waitFor(() => expect(storedHistory()).toHaveLength(1));
    expect(storedHistory()[0].text).toBe('Вопрос перед сбоем');

    // частичный стрим до сбоя: delta не сохраняет
    act(() => ws.receive({ type: 'assistant_delta', content: 'Частичный ' }));
    act(() => ws.receive({ type: 'assistant_delta', content: 'ответ' }));
    await screen.findByText('Частичный ответ');
    expect(storedHistory()).toHaveLength(1);

    // error-кадр завершает ход (turnEndEpoch растёт → эффект persist)
    act(() => ws.receive({ type: 'error', message: 'Сервис недоступен', code: 'backend_unavailable' }));
    await screen.findByRole('alert');
    expect(screen.getByRole('alert').textContent).toBe('Сервис недоступен (backend_unavailable)');

    await waitFor(() => expect(storedHistory()).toHaveLength(2));
    const stored = storedHistory();
    expect(stored[0]).toEqual({ id: expect.any(Number), role: 'user', text: 'Вопрос перед сбоем', table: null });
    expect(stored[1].role).toBe('assistant');
    expect(stored[1].text).toBe('Частичный ответ');
    expect(stored[1].table).toBeNull();
    // упавший ход не потерял user-сообщение: оно остаётся в хранилище
    expect(stored.some((message) => message.text === 'Вопрос перед сбоем')).toBe(true);
  });
});

describe('chatStore: cap-40, изоляция пользователей, memory-фоллбек', () => {
  it('cap-40: save хранит только последние 40 записей, load возвращает их в исходном порядке', () => {
    // как в AiChatPage: список с полейми состояния, включая лишнее поле status
    const messages = Array.from({ length: 45 }, (_, i) => ({
      id: i + 1,
      role: i % 2 === 0 ? 'user' : 'assistant',
      text: `сообщение-${i}`,
      table: null,
      status: i % 2 === 0 ? null : 'готово',
    }));

    chatStore.save(2, messages);

    const loaded = chatStore.load(2);
    expect(loaded).toHaveLength(40);
    // ровно последние 40 (индексы 5..44), без перестановок
    expect(loaded.map((message) => message.text)).toEqual(
      Array.from({ length: 40 }, (_, i) => `сообщение-${i + 5}`)
    );
    expect(loaded[0].text).toBe('сообщение-5');
    expect(loaded[39].text).toBe('сообщение-44');
    // cap применяется и на уровне записи в localStorage
    expect(JSON.parse(localStorage.getItem('kcr.aiChat.history:2'))).toHaveLength(40);
    expect(loaded.every((message) => !('status' in message))).toBe(true);
  });

  it('изоляция ключей: история и conversation_id разных userId не пересекаются', () => {
    chatStore.save(3, [{ id: 1, role: 'user', text: 'История пользователя A', table: null }]);
    chatStore.save(4, [{ id: 2, role: 'user', text: 'История пользователя B', table: null }]);

    const forA = chatStore.load(3);
    const forB = chatStore.load(4);
    expect(forA).toHaveLength(1);
    expect(forA[0].text).toBe('История пользователя A');
    expect(forB).toHaveLength(1);
    expect(forB[0].text).toBe('История пользователя B');
    // под B история A не видна и наоборот
    expect(forB.some((message) => message.text.includes('пользователя A'))).toBe(false);
    expect(forA.some((message) => message.text.includes('пользователя B'))).toBe(false);

    // у каждого пользователя свой conversation_id, стабильный между вызовами
    const convA = chatStore.getConversationId(3);
    const convB = chatStore.getConversationId(4);
    expect(convA).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
    expect(convB).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
    expect(convA).not.toBe(convB);
    expect(chatStore.getConversationId(3)).toBe(convA);
    expect(chatStore.getConversationId(4)).toBe(convB);
    expect(localStorage.getItem('kcr.aiChat.conversation:3')).toBe(convA);
    expect(localStorage.getItem('kcr.aiChat.conversation:4')).toBe(convB);
  });

  it('memory-фоллбек: setItem/getItem localStorage бросают — save/load не бросают, данные из памяти процесса', () => {
    const unavailableStorage = {
      getItem: () => { throw new DOMException('localStorage недоступен', 'SecurityError'); },
      setItem: () => { throw new DOMException('квота исчерпана', 'QuotaExceededError'); },
      removeItem: () => { throw new DOMException('localStorage недоступен', 'SecurityError'); },
      clear: () => { throw new DOMException('localStorage недоступен', 'SecurityError'); },
      key: () => null,
      get length() { return 0; },
    };
    vi.stubGlobal('localStorage', unavailableStorage);

    const messages = [
      { id: 1, role: 'user', text: 'Вопрос без localStorage', table: null },
      { id: 2, role: 'assistant', text: 'Ответ без localStorage', table: null },
    ];

    expect(() => chatStore.save(7, messages)).not.toThrow();
    let loaded;
    expect(() => { loaded = chatStore.load(7); }).not.toThrow();
    // история пережила сбои хранилища в памяти процесса и читается между вызовами
    expect(loaded).toEqual([
      { id: 1, role: 'user', text: 'Вопрос без localStorage', table: null },
      { id: 2, role: 'assistant', text: 'Ответ без localStorage', table: null },
    ]);

    // conversation_id тоже работает через память и стабилен между вызовами
    let conv;
    expect(() => { conv = chatStore.getConversationId(7); }).not.toThrow();
    expect(conv).toMatch(/^[A-Za-z0-9_-]{1,64}$/);
    expect(chatStore.getConversationId(7)).toBe(conv);

    vi.unstubAllGlobals(); // вернуть jsdom localStorage до afterEach-очистки
    // в настоящий localStorage ничего не просочилось — всё жило в памяти
    expect(localStorage.getItem('kcr.aiChat.history:7')).toBeNull();
    expect(localStorage.getItem('kcr.aiChat.conversation:7')).toBeNull();
  });
});

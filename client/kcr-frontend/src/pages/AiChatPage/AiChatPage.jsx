import { useCallback, useEffect, useRef, useState } from 'react';
import { openChatSocket } from '../../api/ai';
import { errorMessage } from '../../api/errors';
import { ErrorBox, PageHeader, Spinner } from '../../components/ui';
import { aiToolLabel } from '../../labels';
import { useAuth } from '../../auth/AuthContext.jsx';
import * as chatStore from './chatStore';
import './AiChatPage.css';

/**
 * UC-1: чат с AI-помощником (WebSocket /api/v1/ai/chat через kcr-backend, протокол §7
 * ARCHITECTURE.md kcr-ml). История диалога хранится в localStorage пользователя
 * (chatStore.js): смена вкладки и переподключение не теряют переписку — kcr-ml привязывает
 * сессию к conversation_id, который уходит в каждом кадре user_message. Ответы стримятся
 * порциями (assistant_delta), выборки данных приходят отдельным кадром data и рендерятся
 * таблицей — числа всегда из источника, не из текста LLM.
 */

const EXAMPLES = [
  'Покажи клиентов, которым пора позвонить повторно',
  'У кого количество непереданных документов не меняется несколько срезов подряд?',
  'Покажи клиентов, которым сегодня требуется внимание',
];

let nextMessageId = 1;

export default function AiChatPage() {
  const { user } = useAuth();
  const userId = user?.id ?? null;
  const [messages, setMessages] = useState([]);
  const [input, setInput] = useState('');
  const [connected, setConnected] = useState(false);
  const [streaming, setStreaming] = useState(false);
  const [error, setError] = useState(null);
  const [connecting, setConnecting] = useState(true);
  const [turnEndEpoch, setTurnEndEpoch] = useState(0);
  const socketRef = useRef(null);
  const assistantIdRef = useRef(null);
  const logRef = useRef(null);
  const connectAttemptRef = useRef(0);
  const conversationIdRef = useRef(null);
  const messagesRef = useRef([]);

  const scrollDown = useCallback(() => {
    requestAnimationFrame(() => {
      const log = logRef.current;
      if (log) log.scrollTop = log.scrollHeight;
    });
  }, []);

  const ensureAssistant = useCallback(() => {
    if (assistantIdRef.current == null) {
      const id = nextMessageId++;
      assistantIdRef.current = id;
      setMessages((prev) => [...prev, { id, role: 'assistant', text: '', table: null, status: null }]);
    }
    return assistantIdRef.current;
  }, []);

  const patchAssistant = useCallback((patch) => {
    const id = ensureAssistant();
    setMessages((prev) => prev.map((m) => (m.id === id ? { ...m, ...patch } : m)));
  }, [ensureAssistant]);

  const appendDelta = useCallback((chunk) => {
    const id = ensureAssistant();
    setMessages((prev) => prev.map((m) => (m.id === id ? { ...m, text: m.text + chunk, status: null } : m)));
    scrollDown();
  }, [ensureAssistant, scrollDown]);

  // Зеркало сообщений для persist по завершении хода (assistant_done / error):
  // в момент кадра state ещё не перерисован, берём зафиксированный список.
  useEffect(() => {
    messagesRef.current = messages;
  }, [messages]);

  // Монтирование страницы (например, возврат на вкладку чата): подтягиваем сохранённую
  // историю и conversation_id сессии. Идентификаторы сообщений переназначаем —
  // nextMessageId живёт с модулем и может пересекаться с сохранёнными.
  useEffect(() => {
    if (userId == null) return undefined;
    conversationIdRef.current = chatStore.getConversationId(userId);
    const stored = chatStore.load(userId);
    if (stored.length > 0) {
      setMessages(stored.map((message) => ({ ...message, id: nextMessageId++ })));
    }
    return undefined;
  }, [userId]);

  const persistMessages = useCallback((list = messagesRef.current) => {
    if (userId == null) return;
    chatStore.save(userId, list);
  }, [userId]);

  // Ход завершён (assistant_done / error): фиксируем историю после перерисовки, когда
  // все сообщения хода уже в state. На каждый assistant_delta не сохраняем.
  useEffect(() => {
    if (turnEndEpoch > 0) persistMessages();
  }, [turnEndEpoch, persistMessages]);

  const connect = useCallback(async () => {
    const attempt = ++connectAttemptRef.current;
    setError(null);
    setConnecting(true);

    let socket;
    try {
      socket = await openChatSocket();
    } catch (err) {
      if (attempt === connectAttemptRef.current) {
        setConnecting(false);
        setError(errorMessage(err));
      }
      return null;
    }
    // Пока выдавался ticket, страница размонтировалась или началось новое подключение
    if (attempt !== connectAttemptRef.current) {
      socket.close(1000);
      return null;
    }
    socketRef.current = socket;

    socket.onopen = () => {
      setConnected(true);
      setConnecting(false);
    };
    socket.onmessage = (event) => {
      let frame;
      try {
        frame = JSON.parse(event.data);
      } catch {
        return;
      }
      switch (frame.type) {
        case 'assistant_delta':
          setStreaming(true);
          appendDelta(frame.content);
          break;
        case 'tool_status':
          patchAssistant({ status: `Запрашиваю данные: ${aiToolLabel(frame.tool)}…` });
          scrollDown();
          break;
        case 'data':
          patchAssistant({ table: { title: frame.title, columns: frame.columns, rows: frame.rows } });
          scrollDown();
          break;
        case 'assistant_done':
          setStreaming(false);
          assistantIdRef.current = null;
          setTurnEndEpoch((epoch) => epoch + 1); // ход завершён — фиксируем историю
          break;
        case 'error':
          setStreaming(false);
          assistantIdRef.current = null;
          setError(`${frame.message} (${frame.code})`);
          setTurnEndEpoch((epoch) => epoch + 1); // ошибка тоже завершает ход
          break;
        default:
          break;
      }
    };
    socket.onclose = (event) => {
      setConnected(false);
      setStreaming(false);
      assistantIdRef.current = null;
      setConnecting(false);
      if (event.code !== 1000 && messages.length === 0) {
        setError('Соединение с AI-сервисом закрыто.');
      }
    };
    return socket;
  }, [appendDelta, messages.length, patchAssistant, scrollDown]);

  useEffect(() => {
    connect();
    return () => {
      connectAttemptRef.current += 1;
      const socket = socketRef.current;
      if (socket) {
        socket.onclose = null; // размонтирование — не показываем ошибку закрытия
        socket.close(1000);
      }
    };
    // connect зависит от messages.length только для текста ошибки; переподключение вручную
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const send = (text) => {
    const content = text.trim();
    const socket = socketRef.current;
    if (!content || !socket || socket.readyState !== WebSocket.OPEN || streaming) return;
    setError(null);
    assistantIdRef.current = null;
    const userMessage = { id: nextMessageId++, role: 'user', text: content };
    setMessages((prev) => [...prev, userMessage]);
    setInput('');
    // conversation_id привязывает ход к сессии в kcr-ml: диалог переживает reconnect.
    socket.send(JSON.stringify({
      type: 'user_message',
      content,
      conversation_id: conversationIdRef.current,
    }));
    persistMessages([...messagesRef.current, userMessage]);
    scrollDown();
  };

  const reconnect = () => {
    // Обработчики старого сокета снимаем: его onclose пришёл бы уже во время нового
    // подключения и сбросил бы connected/connecting у нового. История и conversation_id
    // сохраняются (chatStore) — kcr-ml продолжит ту же сессию.
    const socket = socketRef.current;
    if (socket) {
      socket.onopen = null;
      socket.onmessage = null;
      socket.onclose = null;
      socket.close(1000);
    }
    connect();
  };

  // «Новый чат»: чистит сохранённую историю и открывает новую сессию в kcr-ml
  // (новый conversation_id). Живое соединение не рвём — следующий user_message
  // просто унесёт новый conversation_id.
  const startNewChat = () => {
    if (userId != null) {
      conversationIdRef.current = chatStore.resetConversation(userId);
    }
    assistantIdRef.current = null;
    setMessages([]);
    setStreaming(false);
    setError(null);
  };

  const onKeyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      send(input);
    }
  };

  return (
    <div className="page">
      <PageHeader
        title="Помощник по клиентам"
        subtitle="Вопросы по данным сервиса: клиенты, динамика передачи документов, история контактов. Помощник только читает данные — изменения вносит сотрудник."
        actions={
          <div className="ai-chat-state">
            {connecting ? <Spinner label="Подключение…" /> : (
              <span className={`badge ${connected ? 'badge-on' : 'badge-off'}`}>
                {connected ? 'на связи' : 'нет соединения'}
              </span>
            )}
            <button type="button" className="btn btn-ghost" onClick={startNewChat}>Новый чат</button>
            {!connected && !connecting && (
              <button type="button" className="btn btn-ghost" onClick={reconnect}>Переподключиться</button>
            )}
          </div>
        }
      />

      <ErrorBox message={error} />

      <div className="card ai-chat-card">
        <div className="ai-chat-log" ref={logRef}>
          {messages.length === 0 && (
            <div className="ai-chat-empty">
              <p>Задайте вопрос по данным — например:</p>
              <div className="chips">
                {EXAMPLES.map((example) => (
                  <button key={example} type="button" className="chip" onClick={() => send(example)}>
                    {example}
                  </button>
                ))}
              </div>
            </div>
          )}
          {messages.map((message) => (
            <div key={message.id} className={`ai-msg ai-msg-${message.role}`}>
              <div className="ai-msg-author">{message.role === 'user' ? 'Вы' : 'AI-помощник'}</div>
              {message.status && <div className="ai-msg-status">{message.status}</div>}
              {message.text && <div className="ai-msg-text">{message.text}</div>}
              {message.table && <ChatTable table={message.table} />}
            </div>
          ))}
          {streaming && <div className="ai-typing">помощник печатает…</div>}
        </div>
        <div className="ai-chat-input">
          <textarea
            value={input}
            onChange={(event) => setInput(event.target.value)}
            onKeyDown={onKeyDown}
            placeholder={connected ? 'Спросите о клиентах, долгах, контактах…' : 'Нет соединения — переподключитесь'}
            rows={2}
            disabled={!connected || streaming}
          />
          <button
            type="button"
            className="btn btn-primary"
            onClick={() => send(input)}
            disabled={!connected || streaming || !input.trim()}
          >
            Отправить
          </button>
        </div>
      </div>
    </div>
  );
}

function ChatTable({ table }) {
  return (
    <div className="table-wrap ai-chat-table">
      <div className="ai-table-title">{table.title}</div>
      <table className="table">
        <thead>
          <tr>{table.columns.map((column) => <th key={column}>{column}</th>)}</tr>
        </thead>
        <tbody>
          {table.rows.map((row, index) => (
            <tr key={index}>
              {row.map((cell, cellIndex) => <td key={cellIndex}>{cell ?? '—'}</td>)}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

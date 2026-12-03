import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { createLetterDraft, fetchLetterTemplates } from '../api/ai';
import { fetchClient, fetchClients } from '../api/clients';
import { fetchEvents } from '../api/events';
import { errorMessage } from '../api/errors';
import { sendLetter } from '../api/letters';
import { ErrorBox, Spinner } from '../components/ui';
import { formatDateTime } from '../labels';

const CALL_TYPE = 'CALL';

/** Русская форма существительного по числу: plural(2, ['совпадение','совпадения','совпадений']). */
function plural(count, forms) {
  const mod10 = count % 10;
  const mod100 = count % 100;
  if (mod10 === 1 && mod100 !== 11) return forms[0];
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return forms[1];
  return forms[2];
}

/**
 * UC-6: конструктор письма. Данные в черновик подставляет сервис только из
 * подтверждённых источников (карточка клиента, срез, звонок, претензия);
 * недостающие значения приходят явными маркерами. Пользователь проверяет и
 * правит текст; отправка — только после явного подтверждения, через бэкенд
 * (SMTP или заглушка Mailpit).
 */
export default function LettersPage() {
  const [templates, setTemplates] = useState([]);
  const [templateId, setTemplateId] = useState('');
  const [search, setSearch] = useState('');
  const [clients, setClients] = useState([]);
  const [clientId, setClientId] = useState('');
  const [events, setEvents] = useState([]);
  const [eventId, setEventId] = useState('');
  const [draft, setDraft] = useState(null);
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);
  const [copied, setCopied] = useState(false);
  const [recipient, setRecipient] = useState(null);
  const [confirmed, setConfirmed] = useState(false);
  const [sending, setSending] = useState(false);
  const [sent, setSent] = useState(null);
  const [searching, setSearching] = useState(false);
  const [searchResult, setSearchResult] = useState(null);
  const [eventsLoading, setEventsLoading] = useState(false);

  useEffect(() => {
    fetchLetterTemplates()
      .then((data) => {
        setTemplates(data.templates ?? []);
        setTemplateId(data.templates?.[0]?.id ?? '');
      })
      .catch((err) => setError(errorMessage(err)));
  }, []);

  const selectedTemplate = useMemo(
    () => templates.find((template) => template.id === templateId) ?? null,
    [templates, templateId]
  );

  const loadClients = useCallback(async () => {
    setError(null);
    setSearching(true);
    try {
      const page = await fetchClients({ search: search.trim() || undefined, size: 20 });
      const content = page.content ?? [];
      const total = page.totalElements ?? content.length;
      setClients(content);
      setSearchResult({ total, shown: content.length });
      // единственное совпадение выбираем сами — меньше кликов
      if (total === 1 && content.length === 1) {
        setClientId(String(content[0].id));
      }
    } catch (err) {
      setSearchResult(null);
      setError(errorMessage(err));
    } finally {
      setSearching(false);
    }
  }, [search]);

  // Звонки выбранного клиента — только их можно подставить в письмо.
  useEffect(() => {
    setEventId('');
    if (!clientId) {
      setEvents([]);
      setEventsLoading(false);
      return undefined;
    }
    let cancelled = false;
    setEventsLoading(true);
    fetchEvents(Number(clientId), { page: 0, size: 100 })
      .then((page) => {
        if (!cancelled) setEvents((page.content ?? []).filter((event) => event.type === CALL_TYPE));
      })
      .catch(() => {
        if (!cancelled) setEvents([]);
      })
      .finally(() => {
        if (!cancelled) setEventsLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [clientId]);

  // Получатель письма — только из карточки клиента.
  useEffect(() => {
    setRecipient(null);
    if (!clientId) {
      return undefined;
    }
    let cancelled = false;
    fetchClient(Number(clientId))
      .then((client) => {
        if (!cancelled) setRecipient(client.contactEmail ?? null);
      })
      .catch(() => {
        if (!cancelled) setRecipient(null);
      });
    return () => {
      cancelled = true;
    };
  }, [clientId]);

  const resetDraft = () => {
    setDraft(null);
    setSubject('');
    setBody('');
    setCopied(false);
    setConfirmed(false);
    setSent(null);
  };

  const changeTemplate = (value) => {
    setTemplateId(value);
    setEventId('');
    resetDraft();
  };

  const changeClient = (value) => {
    setClientId(value);
    resetDraft();
  };

  const generate = async () => {
    if (!templateId || !clientId) {
      setError('Выберите шаблон и клиента');
      return;
    }
    setBusy(true);
    setError(null);
    setCopied(false);
    setConfirmed(false);
    setSent(null);
    try {
      const result = await createLetterDraft({
        templateId,
        clientId: Number(clientId),
        eventId: eventId ? Number(eventId) : null,
      });
      setDraft(result);
      setSubject(result.subject);
      setBody(result.body);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(`Тема: ${subject}\n\n${body}`);
      setCopied(true);
    } catch {
      setError('Не удалось скопировать в буфер обмена — выделите текст вручную');
    }
  };

  // Отправка: бэкенд требует confirm=true, UI требует отметку «проверил».
  const send = async () => {
    if (!draft || !clientId) return;
    setSending(true);
    setError(null);
    setSent(null);
    try {
      const result = await sendLetter(Number(clientId), { subject, body, confirm: true });
      setSent(result);
      setConfirmed(false);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setSending(false);
    }
  };

  return (
    <div className="page">
      <div className="page-head">
        <h1>Письма</h1>
      </div>
      <p className="hint page-hint">
        Черновик собирается по согласованному шаблону из подтверждённых данных. Недостающие
        значения отмечены прямо в тексте — проверьте и отредактируйте письмо. Отправка — только
        после явного подтверждения; на стенде письма перехватывает Mailpit.
      </p>

      <ErrorBox message={error} />

      <section className="card">
        <h2>Шаблон и данные</h2>

        <label className="field">
          <span>Шаблон письма</span>
          <select value={templateId} onChange={(e) => changeTemplate(e.target.value)}>
            {templates.map((template) => (
              <option key={template.id} value={template.id}>
                {template.name}
              </option>
            ))}
          </select>
        </label>

        {selectedTemplate && (
          <>
            <p className="hint">{selectedTemplate.description}</p>
            <div className="codes-list">
              <h4>Переменные шаблона</h4>
              <span className="codes-items">
                {selectedTemplate.variables.map((variable) => (
                  <span key={variable.key} className="badge badge-code" title={variable.description}>
                    {variable.label}
                  </span>
                ))}
              </span>
            </div>
          </>
        )}

        <div className="import-controls" style={{ alignItems: 'flex-end' }}>
          <label className="field field-inline">
            <span>Поиск клиента</span>
            <input
              type="text"
              value={search}
              placeholder="код KCR или ИНН"
              onChange={(e) => {
                setSearch(e.target.value);
                setSearchResult(null);
              }}
              onKeyDown={(e) => {
                if (e.key === 'Enter') {
                  e.preventDefault();
                  loadClients();
                }
              }}
            />
          </label>
          <button type="button" className="btn" onClick={loadClients} disabled={searching}>
            {searching ? 'Ищем…' : 'Найти'}
          </button>
        </div>
        {searchResult && (
          <p className="hint" role="status" style={{ marginTop: 0 }}>
            {searchResult.total === 0
              ? 'Совпадений не найдено'
              : searchResult.total === 1
                ? 'Найден 1 клиент — выбран автоматически'
                : `Найдено ${searchResult.total} ${plural(searchResult.total, [
                    'совпадение',
                    'совпадения',
                    'совпадений',
                  ])}${
                    searchResult.shown < searchResult.total ? ` (показаны первые ${searchResult.shown})` : ''
                  }`}
          </p>
        )}

        <label className="field">
          <span>Клиент</span>
          <select value={clientId} onChange={(e) => changeClient(e.target.value)}>
            <option value="">— выберите клиента —</option>
            {clients.map((client) => (
              <option key={client.id} value={client.id}>
                {client.kcrCode} — {client.organizationName}
              </option>
            ))}
          </select>
        </label>

        <label className="field">
          <span>Звонок (необязательно)</span>
          <select
            value={eventId}
            onChange={(e) => setEventId(e.target.value)}
            disabled={!clientId || eventsLoading}
          >
            <option value="">— последний звонок клиента (авто) —</option>
            {events.map((event) => (
              <option key={event.id} value={event.id}>
                {formatDateTime(event.createdAt)} — {event.callResult ?? 'звонок'}
              </option>
            ))}
          </select>
        </label>
        {clientId && (
          <p className="hint" style={{ marginTop: 0 }}>
            {eventsLoading && 'Загружаем звонки…'}
            {!eventsLoading && events.length === 0 && (
              <>
                У клиента пока нет зафиксированных звонков — письмо можно сформировать и без звонка.
                Звонок добавляется в <Link to={`/clients/${clientId}`}>карточке клиента</Link>.
              </>
            )}
            {!eventsLoading &&
              events.length > 0 &&
              `Доступно звонков: ${events.length}. Если не выбрать, в письмо подставится последний звонок клиента.`}
          </p>
        )}

        <div className="import-controls">
          <button type="button" className="btn btn-primary" disabled={busy} onClick={generate}>
            {busy ? 'Формируем…' : 'Сформировать черновик'}
          </button>
          {busy && <Spinner label="Собираем данные…" />}
        </div>
      </section>

      {draft && (
        <section className="card">
          <h2>Черновик — проверьте и отредактируйте</h2>

          {draft.missingVariables.length > 0 && (
            <div className="error-box" role="alert">
              Не хватило подтверждённых данных — отмечено в тексте:{' '}
              {draft.missingVariables.join(', ')}. Заполните вручную.
            </div>
          )}

          <label className="field">
            <span>Тема</span>
            <input type="text" value={subject} onChange={(e) => setSubject(e.target.value)} />
          </label>

          <label className="field">
            <span>Текст письма (можно править)</span>
            <textarea rows={16} value={body} onChange={(e) => setBody(e.target.value)} />
          </label>

          <div className="import-controls">
            <button type="button" className="btn" onClick={copy}>
              {copied ? 'Скопировано' : 'Скопировать письмо'}
            </button>
          </div>

          <h3>Предпросмотр</h3>
          <div className="card" style={{ whiteSpace: 'pre-wrap' }}>
            <strong>{subject}</strong>
            {'\n\n'}
            {body}
          </div>

          <h3>Отправка</h3>
          <p className="hint">
            Получатель: {recipient ?? 'у клиента не указан email — отправка недоступна'}.
            На стенде письма перехватывает Mailpit:{' '}
            <a href="http://localhost:8025" target="_blank" rel="noreferrer">
              http://localhost:8025
            </a>
            .
          </p>

          {sent && (
            <div className="card" style={{ background: '#f0fdf4', borderColor: '#86efac', color: '#166534' }}>
              Письмо отправлено (режим: {sent.mode}) на {sent.to}.
              {sent.originalTo && <> Исходный получатель: {sent.originalTo}.</>}
            </div>
          )}

          <label style={{ display: 'flex', alignItems: 'center', gap: '8px', margin: '12px 0' }}>
            <input
              type="checkbox"
              checked={confirmed}
              onChange={(e) => setConfirmed(e.target.checked)}
            />
            Я проверил текст письма и подтверждаю отправку
          </label>

          <button
            type="button"
            className="btn btn-primary"
            disabled={!confirmed || !recipient || sending}
            onClick={send}
            title={recipient ? 'Отправить письмо клиенту' : 'В карточке клиента нет email'}
          >
            {sending ? 'Отправляем…' : 'Отправить письмо'}
          </button>

          <p className="hint">
            Копирование остаётся для ручной отправки из внешней почты; отправка через сервис
            выполняется бэкендом после подтверждения.
          </p>
        </section>
      )}
    </div>
  );
}

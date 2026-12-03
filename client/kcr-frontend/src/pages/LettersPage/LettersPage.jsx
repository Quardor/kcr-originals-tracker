import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { createLetterDraft, fetchLetterTemplates } from '../../api/ai';
import { fetchClient, fetchClients } from '../../api/clients';
import { fetchEvents } from '../../api/events';
import { errorMessage } from '../../api/errors';
import { sendLetter } from '../../api/letters';
import { ErrorBox, PageHeader } from '../../components/ui';
import { formatDateTime } from '../../labels';
import './LettersPage.css';

const CALL_TYPE = 'CALL';

const SOURCE_LABELS = {
  client: 'карточка',
  snapshot: 'срез',
  call: 'звонок',
  claim: 'претензия',
};

function plural(count, forms) {
  const mod10 = count % 10;
  const mod100 = count % 100;
  if (mod10 === 1 && mod100 !== 11) return forms[0];
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return forms[1];
  return forms[2];
}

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
    [templates, templateId],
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
    resetDraft();
  };

  const changeClient = (value) => {
    setClientId(value);
    setEventId('');
    resetDraft();
  };

  const changeEvent = (value) => {
    setEventId(value);
    resetDraft();
  };

  const generateDraft = async () => {
    if (!clientId || !templateId) {
      setError('Выберите клиента и шаблон письма');
      return;
    }
    setBusy(true);
    setError(null);
    setSent(null);
    try {
      const result = await createLetterDraft({
        clientId: Number(clientId),
        templateId,
        ...(eventId ? { eventId: Number(eventId) } : {}),
      });
      setDraft(result);
      setSubject(result.subject ?? '');
      setBody(result.body ?? '');
      setConfirmed(false);
      setCopied(false);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  const copyDraft = async () => {
    try {
      await navigator.clipboard.writeText(`${subject}\n\n${body}`);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      setError('Не удалось скопировать текст — выделите и скопируйте вручную');
    }
  };

  const send = async () => {
    setSending(true);
    setError(null);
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

  const searchMessage = searchResult
    ? searchResult.total === 0
      ? 'Совпадений не найдено'
      : searchResult.total === 1
        ? 'Найден 1 клиент — выбран автоматически'
        : `Найдено ${searchResult.total} ${plural(searchResult.total, [
            'совпадение',
            'совпадения',
            'совпадений',
          ])}${searchResult.shown < searchResult.total ? ` (показаны первые ${searchResult.shown})` : ''}`
    : null;

  return (
    <div className="letters-page">
      <PageHeader
        title="Письма"
        subtitle="Черновик из подтверждённых данных, проверка и отправка только после подтверждения"
      />

      <ErrorBox message={error} />

      <section className="letters-card">
        <h2 className="letters-section-title">1. Клиент и звонок</h2>
        <div className="letters-row">
          <label className="letters-field letters-field-inline">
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
          <button type="button" className="letters-btn" onClick={loadClients} disabled={searching}>
            {searching ? 'Ищем…' : 'Найти'}
          </button>
        </div>
        {searchMessage && (
          <p className="letters-hint" role="status">
            {searchMessage}
          </p>
        )}

        <label className="letters-field">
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

        <label className="letters-field">
          <span>Звонок (необязательно)</span>
          <select
            value={eventId}
            onChange={(e) => changeEvent(e.target.value)}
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
          <p className="letters-hint">
            {eventsLoading && 'Загружаем звонки…'}
            {!eventsLoading && events.length === 0 && (
              <>
                У клиента пока нет зафиксированных звонков — письмо можно сформировать и без звонка.
                Звонок добавляется в <Link to={`/clients/${clientId}`}>карточке клиента</Link>.
              </>
            )}
            {!eventsLoading &&
              events.length > 0 &&
              `Доступно звонков: ${events.length}. Если не выбрать, подставится последний.`}
          </p>
        )}
      </section>

      <section className="letters-card">
        <h2 className="letters-section-title">2. Шаблон</h2>
        <label className="letters-field">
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
            <p className="letters-hint">{selectedTemplate.description}</p>
            <div className="letters-badges">
              {(selectedTemplate.variables ?? []).map((variable) => (
                <span key={variable.key} className="letters-badge">
                  {variable.label}
                  <span className="letters-badge-source">
                    {SOURCE_LABELS[variable.source] ?? variable.source}
                  </span>
                </span>
              ))}
            </div>
          </>
        )}
        <div className="letters-actions">
          <button
            type="button"
            className="letters-btn"
            disabled={!clientId || !templateId || busy}
            onClick={generateDraft}
          >
            {busy ? 'Формируем…' : 'Сформировать черновик'}
          </button>
        </div>
      </section>

      {draft && (
        <section className="letters-card">
          <h2 className="letters-section-title">3. Черновик</h2>
          {draft.missing?.length > 0 && (
            <p className="letters-hint letters-hint-warn">
              Нет подтверждённых значений: {draft.missing.join(', ')}. В тексте они помечены
              маркером «[НЕ ЗАПОЛНЕНО: …]» — заполните вручную перед отправкой.
            </p>
          )}
          <label className="letters-field">
            <span>Тема</span>
            <input value={subject} onChange={(e) => setSubject(e.target.value)} />
          </label>
          <label className="letters-field">
            <span>Текст письма</span>
            <textarea
              className="letters-textarea"
              value={body}
              rows={14}
              onChange={(e) => setBody(e.target.value)}
            />
          </label>
          <div className="letters-actions">
            <button type="button" className="letters-btn letters-btn-secondary" onClick={copyDraft}>
              {copied ? 'Скопировано' : 'Скопировать текст'}
            </button>
            {recipient ? (
              <span className="letters-hint">Получатель: {recipient}</span>
            ) : (
              <span className="letters-hint">
                В карточке клиента нет email — отправить через сервис нельзя, только скопировать.
              </span>
            )}
          </div>
        </section>
      )}

      {draft && (
        <section className="letters-card">
          <h2 className="letters-section-title">4. Отправка</h2>
          <label className="letters-check">
            <input
              type="checkbox"
              checked={confirmed}
              onChange={(e) => setConfirmed(e.target.checked)}
            />
            Я проверил текст письма и подтверждаю отправку
          </label>
          <div className="letters-actions">
            <button
              type="button"
              className="letters-btn"
              disabled={!confirmed || !recipient || sending}
              onClick={send}
              title={recipient ? 'Отправить письмо клиенту' : 'В карточке клиента нет email'}
            >
              {sending ? 'Отправляем…' : 'Отправить письмо'}
            </button>
            <Link to={`/clients/${clientId}`} className="letters-link">
              Карточка клиента
            </Link>
          </div>
          {sent && (
            <div className="letters-success" role="status">
              <strong>Письмо отправлено.</strong> Режим: {sent.mode}. Конверт: {sent.to}. Исходный
              получатель: {sent.originalTo}.
              {sent.mode === 'stub' && (
                <>
                  {' '}
                  Письмо перехвачено заглушкой — смотрите{' '}
                  <a href="http://localhost:8025" target="_blank" rel="noreferrer">
                    Mailpit
                  </a>
                  .
                </>
              )}
            </div>
          )}
          <p className="letters-hint">
            Отправка выполняется бэкендом только после подтверждения; получатель берётся из карточки
            клиента.
          </p>
        </section>
      )}
    </div>
  );
}

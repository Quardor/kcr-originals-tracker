import { useCallback, useEffect, useMemo, useState } from 'react';
import { createLetterDraft, fetchLetterTemplates } from '../api/ai';
import { fetchClients } from '../api/clients';
import { fetchEvents } from '../api/events';
import { errorMessage } from '../api/errors';
import { ErrorBox, Spinner } from '../components/ui';
import { formatDateTime } from '../labels';

const CALL_TYPE = 'CALL';

/**
 * UC-6: конструктор письма. Данные в черновик подставляет сервис только из
 * подтверждённых источников (карточка клиента, срез, звонок, претензия);
 * недостающие значения приходят явными маркерами. Пользователь обязательно
 * проверяет и правит текст. Отправка из сервиса не выполняется — вне scope.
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
    try {
      const page = await fetchClients({ search: search.trim() || undefined, size: 20 });
      setClients(page.content ?? []);
    } catch (err) {
      setError(errorMessage(err));
    }
  }, [search]);

  // Звонки выбранного клиента — только их можно подставить в письмо.
  useEffect(() => {
    setEventId('');
    if (!clientId) {
      setEvents([]);
      return undefined;
    }
    let cancelled = false;
    fetchEvents(Number(clientId), { page: 0, size: 100 })
      .then((page) => {
        if (!cancelled) setEvents((page.content ?? []).filter((event) => event.type === CALL_TYPE));
      })
      .catch(() => {
        if (!cancelled) setEvents([]);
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

  return (
    <div className="page">
      <div className="page-head">
        <h1>Письма</h1>
      </div>
      <p className="hint page-hint">
        Черновик собирается по согласованному шаблону из подтверждённых данных. Недостающие
        значения отмечены прямо в тексте — проверьте и отредактируйте письмо перед отправкой.
        Отправка из сервиса не выполняется.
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
              onChange={(e) => setSearch(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') loadClients();
              }}
            />
          </label>
          <button type="button" className="btn" onClick={loadClients}>
            Найти
          </button>
        </div>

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
          <select value={eventId} onChange={(e) => setEventId(e.target.value)} disabled={!clientId}>
            <option value="">— последний звонок клиента —</option>
            {events.map((event) => (
              <option key={event.id} value={event.id}>
                {formatDateTime(event.createdAt)} — {event.callResult ?? 'звонок'}
              </option>
            ))}
          </select>
        </label>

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

          <p className="hint">
            Отправка писем из сервиса не выполняется (вне scope): скопируйте готовый текст
            и отправьте его вручную после проверки.
          </p>
        </section>
      )}
    </div>
  );
}

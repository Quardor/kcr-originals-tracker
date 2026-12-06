import { useEffect, useState } from 'react';
import { createEmailDraft, fetchEmailTemplates } from '../../api/emails';
import { errorMessage } from '../../api/errors';
import { ErrorBox, Modal, Spinner } from '../../components/ui';
import './EmailComposeModal.css';

/** Тема для показа: плейсхолдеры карточки заменяются её данными (сырой шаблон остаётся на бэкенде). */
function displaySubject(subject, client) {
  return (subject ?? '')
    .replace(/\{\{organizationName\}\}/g, client?.organizationName ?? '')
    .replace(/\{\{kcrCode\}\}/g, client?.kcrCode ?? '');
}

/**
 * Модалка «Составить письмо» (§9.2): выбор шаблона, получатель, ручные поля extras.
 * Сабмит просит бэкенд заполнить шаблон с помощью ИИ и создать PENDING-черновик.
 *
 * @param {object} props
 * @param {object} props.client карточка клиента (contactEmail, organizationName, kcrCode)
 * @param {object|null} [props.initial] начальные значения для «Перегенерировать»:
 *   { templateCode, recipientEmail, extras }
 * @param {function} props.onClose закрыть модалку
 * @param {function} props.onCreated вызывается после создания черновика (аргумент — payload запроса)
 */
export default function EmailComposeModal({ client, initial, onClose, onCreated }) {
  const [templates, setTemplates] = useState(null);
  const [defaults, setDefaults] = useState({});
  const [loadError, setLoadError] = useState(null);
  const [templateCode, setTemplateCode] = useState(initial?.templateCode ?? '');
  const [recipient, setRecipient] = useState(initial?.recipientEmail ?? client?.contactEmail ?? '');
  const [extras, setExtras] = useState(initial?.extras ?? {});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    let cancelled = false;
    fetchEmailTemplates()
      .then((data) => {
        if (cancelled) return;
        setTemplates(data.templates);
        setDefaults(data.defaults ?? {});
        if (!initial?.templateCode && data.templates?.length > 0) {
          setTemplateCode(data.templates[0].code);
        }
      })
      .catch((err) => {
        if (!cancelled) setLoadError(errorMessage(err));
      });
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const template = templates?.find((t) => t.code === templateCode) ?? null;

  // Введённое значение приоритетнее префилла из defaults (period/deadline всегда пустые).
  const extraValue = (key) => extras[key] ?? defaults[key] ?? '';

  const setExtra = (key, value) => {
    setExtras((prev) => ({ ...prev, [key]: value }));
  };

  const submit = async (event) => {
    event.preventDefault();
    if (!template) return;
    setBusy(true);
    setError(null);
    try {
      const payload = {
        templateCode: template.code,
        recipientEmail: recipient.trim(),
        extras: Object.fromEntries(
          template.extras.map((meta) => [meta.key, extraValue(meta.key).trim()])
        ),
      };
      await createEmailDraft(client.id, payload);
      onCreated?.(payload);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal title="Составить письмо" onClose={onClose} width="640px">
      {loadError && <ErrorBox message={loadError} />}
      {!templates && !loadError && <Spinner label="Загружаем шаблоны…" />}
      {templates && (
        <form className="email-compose-form" onSubmit={submit}>
          <ErrorBox message={error} />

          <div className="email-templates" role="radiogroup" aria-label="Тема письма">
            {templates.map((tpl) => (
              <label key={tpl.code} className={`email-template ${tpl.code === templateCode ? 'is-selected' : ''}`}>
                <input
                  type="radio"
                  name="email-template"
                  value={tpl.code}
                  checked={tpl.code === templateCode}
                  onChange={() => setTemplateCode(tpl.code)}
                />
                <span className="email-template-text">
                  <span className="email-template-name">{tpl.name}</span>
                  <span className="email-template-subject">{displaySubject(tpl.subject, client)}</span>
                </span>
              </label>
            ))}
          </div>

          <label className="field">
            <span>
              Получатель <span className="required">*</span>
            </span>
            <input
              type="email"
              required
              value={recipient}
              onChange={(event) => setRecipient(event.target.value)}
            />
          </label>

          {template && template.extras.length > 0 && (
            <div className="email-extras form-grid">
              {template.extras.map((meta) => (
                <label key={meta.key} className="field">
                  <span>
                    {meta.label}
                    {meta.required && <span className="required"> *</span>}
                  </span>
                  <input
                    value={extraValue(meta.key)}
                    required={meta.required}
                    onChange={(event) => setExtra(meta.key, event.target.value)}
                  />
                </label>
              ))}
            </div>
          )}

          <div className="email-compose-actions">
            <button type="submit" className="btn btn-primary" disabled={busy}>
              {busy && <span className="spinner" aria-hidden="true" />}
              {busy ? 'ИИ заполняет письмо…' : 'Составить письмо с помощью ИИ'}
            </button>
            <button type="button" className="btn btn-ghost" onClick={onClose} disabled={busy}>
              Отмена
            </button>
          </div>
        </form>
      )}
    </Modal>
  );
}

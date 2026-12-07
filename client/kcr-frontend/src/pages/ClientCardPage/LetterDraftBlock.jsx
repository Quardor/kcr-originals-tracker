import { useState } from 'react';
import { sendEmailDraft } from '../../api/emails';
import { errorMessage } from '../../api/errors';
import { ErrorBox, Spinner } from '../../components/ui';
import './LetterDraftBlock.css';

/**
 * Блок ревью письма (§9.3): свежий PENDING-черновик с кнопками «Подтвердить и отправить»
 * (реальная SMTP-отправка на бэкенде) и «Перегенерировать» (заново открыть модалку
 * составления с тем же шаблоном и исходными значениями — создастся новый черновик).
 *
 * @param {object} props
 * @param {object} props.draft PENDING-черновик (EmailDraftResponse)
 * @param {function} props.onSent вызывается после успешной отправки (аргумент — обновлённый черновик)
 * @param {function} props.onRegenerate открыть модалку составления для этого черновика
 */
export default function LetterDraftBlock({ draft, onSent, onRegenerate }) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  const send = async () => {
    setBusy(true);
    setError(null);
    try {
      const sent = await sendEmailDraft(draft.clientId, draft.id);
      onSent?.(sent);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <section className="letter-draft-block">
      <div className="letter-draft-head">
        <h2>Письмо на отправку</h2>
        <span className="letter-draft-template">{draft.templateName ?? draft.templateCode}</span>
      </div>
      <p className="letter-draft-recipient">Получатель: {draft.recipientEmail}</p>
      <p className="letter-draft-subject">{draft.subject}</p>
      <pre className="letter-draft-body">{draft.body}</pre>
      {error && <ErrorBox message={error} />}
      {busy && <Spinner label="Отправка письма…" />}
      <div className="letter-draft-actions">
        <button type="button" className="btn btn-primary" onClick={send} disabled={busy}>
          Подтвердить и отправить
        </button>
        <button type="button" className="btn btn-ghost" onClick={onRegenerate} disabled={busy}>
          Перегенерировать
        </button>
      </div>
    </section>
  );
}

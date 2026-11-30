import { stageLabel } from '../../labels';
import { contactCaption, contactState, formatDay } from '../../utils/format';
import './NextActionCard.css';

/** Тёмная карточка «Следующее действие»: ближайший контакт по клиенту. */
export default function NextActionCard({ client }) {
  const has = Boolean(client.nextContactAt);
  const state = contactState(client.nextContactAt);

  return (
    <section className="next-action">
      <div className="next-action-top">
        <span className="next-action-label">Следующее действие</span>
        {has && state !== 'future' && (
          <span className={`next-action-flag ${state === 'overdue' ? 'is-overdue' : ''}`}>
            {contactCaption(client.nextContactAt)}
          </span>
        )}
      </div>
      <h2>{has ? 'Связаться с клиентом' : 'Контакт не назначен'}</h2>
      <p className="next-action-date">{has ? formatDay(client.nextContactAt) : '—'}</p>
      <p className="next-action-note">Текущий этап: {stageLabel(client.stage)}</p>
    </section>
  );
}

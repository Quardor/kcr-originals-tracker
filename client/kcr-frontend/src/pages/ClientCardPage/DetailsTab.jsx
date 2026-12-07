import { ClientTypeBadges, TriStateBadge, displayedClientTypes } from '../../components/ui';
import { formatDay } from '../../utils/format';
import './DetailsTab.css';

function Field({ label, children }) {
  return (
    <div className="detail-field">
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

/** Вкладка «Реквизиты и контакты»: основное, статусы KCR и признаки, контактные данные. */
export default function DetailsTab({ client }) {
  return (
    <div className="details-tab">
      <section className="card">
        <h2>Реквизиты</h2>
        <dl className="details-grid">
          <Field label="Код KCR"><span className="mono">{client.kcrCode}</span></Field>
          <Field label="ИНН"><span className="mono">{client.inn}</span></Field>
          <Field label="КПП"><span className="mono">{client.kpp ?? '—'}</span></Field>
          <Field label="Организация">{client.organizationName}</Field>
          <Field label="Внутренний ID / лицевой счёт">{client.internalId ?? '—'}</Field>
          <Field label="Тип клиента"><ClientTypeBadges types={displayedClientTypes(client)} /></Field>
          <Field label="Дата начала работы">{client.workStartDate ? formatDay(client.workStartDate) : '—'}</Field>
        </dl>
      </section>

      <section className="card">
        <h2>Статусы и признаки</h2>
        <dl className="details-grid">
          <Field label="KCR действует">
            <TriStateBadge value={client.kcrActive} positive="действует" negative="не действует" />
          </Field>
          <Field label="KCR заблокирован">
            <TriStateBadge value={client.kcrBlocked} positive="заблокирован" negative="не заблокирован" />
          </Field>
          <Field label="Тариф">{client.tariff ?? '—'}</Field>
          <Field label="Время от Екатеринбурга">{client.ekbTravelTime ?? '—'}</Field>
          <Field label="Менеджер">{client.manager ?? '—'}</Field>
          <Field label="Специальные признаки">
            {client.flags?.length ? (
              <span className="flags-list">
                {client.flags.map((f) => (
                  <span key={f} className="badge badge-flag">{f}</span>
                ))}
              </span>
            ) : (
              '—'
            )}
          </Field>
        </dl>
      </section>

      <section className="card">
        <h2>Контакты</h2>
        <dl className="details-grid">
          <Field label="Контактное лицо">{client.contactPerson ?? '—'}</Field>
          <Field label="Телефон">{client.contactPhone ?? '—'}</Field>
          <Field label="Email">
            {client.contactEmail ? <a href={`mailto:${client.contactEmail}`}>{client.contactEmail}</a> : '—'}
          </Field>
          <Field label="В сервисе с">
            {client.createdAt ? new Date(client.createdAt).toLocaleDateString('ru-RU') : '—'}
          </Field>
        </dl>
      </section>
    </div>
  );
}

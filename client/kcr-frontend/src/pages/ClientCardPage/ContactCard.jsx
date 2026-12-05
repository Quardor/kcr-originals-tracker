import './ContactCard.css';

export default function ContactCard({ client }) {
  const { contactPerson, contactEmail, contactPhone } = client;
  const empty = !contactPerson && !contactEmail && !contactPhone;

  return (
    <section className="card contact-card">
      <span className="contact-card-label">Контактное лицо</span>
      {empty ? (
        <p className="muted">Контакты не указаны</p>
      ) : (
        <>
          {contactPerson && <h3>{contactPerson}</h3>}
          {contactEmail && (
            <a className="contact-card-mono" href={`mailto:${contactEmail}`}>{contactEmail}</a>
          )}
          {contactPhone && <p>Телефон <span>{contactPhone}</span></p>}
        </>
      )}
    </section>
  );
}

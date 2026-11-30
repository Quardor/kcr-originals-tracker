import './PageHeader.css';

/** Заголовок страницы: крупный title, подзаголовок и блок действий справа. */
export default function PageHeader({ title, subtitle, actions, back }) {
  return (
    <header className="page-header">
      {back}
      <div className="page-header-row">
        <div className="page-header-text">
          <h1>{title}</h1>
          {subtitle && <div className="page-header-sub">{subtitle}</div>}
        </div>
        {actions && <div className="page-header-actions">{actions}</div>}
      </div>
    </header>
  );
}

import './Tabs.css';

/**
 * Вкладки с подчёркиванием. items: [{ key, label, count? }].
 * Управляется снаружи (active + onChange), чтобы страница сама решала, что показывать.
 */
export default function Tabs({ items, active, onChange, label }) {
  return (
    <div className="tabs" role="tablist" aria-label={label}>
      {items.map((item) => (
        <button
          key={item.key}
          type="button"
          role="tab"
          aria-selected={active === item.key}
          className={`tabs-item ${active === item.key ? 'is-active' : ''}`}
          onClick={() => onChange(item.key)}
        >
          {item.label}
          {item.count !== undefined && item.count !== null && (
            <span className="tabs-count"> · {item.count}</span>
          )}
        </button>
      ))}
    </div>
  );
}

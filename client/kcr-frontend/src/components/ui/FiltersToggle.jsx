/** Кнопка «Фильтры»: подсвечена, когда панель открыта; бейдж показывает число активных фильтров. */
export default function FiltersToggle({ open, count, onClick }) {
  return (
    <button
      type="button"
      className={`btn filters-toggle ${open ? 'is-open' : ''}`}
      aria-expanded={open}
      onClick={onClick}
    >
      <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true">
        <path d="M2 4h12M2 8h12M2 12h12" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
        <circle cx="5" cy="4" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
        <circle cx="11" cy="8" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
        <circle cx="6.5" cy="12" r="1.7" fill="var(--color-surface)" stroke="currentColor" strokeWidth="1.5" />
      </svg>
      Фильтры
      {count > 0 && <span className="filters-count">{count}</span>}
    </button>
  );
}

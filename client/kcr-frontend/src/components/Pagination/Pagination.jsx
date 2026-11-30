import './Pagination.css';

/** Окно номеров страниц с многоточиями: 1 … 4 5 6 … 21. */
function pageWindow(current, total) {
  if (total <= 7) return Array.from({ length: total }, (_, i) => i);
  const pages = new Set([0, total - 1, current - 1, current, current + 1]);
  if (current <= 2) [1, 2, 3].forEach((p) => pages.add(p));
  if (current >= total - 3) [total - 2, total - 3, total - 4].forEach((p) => pages.add(p));
  const sorted = [...pages].filter((p) => p >= 0 && p < total).sort((a, b) => a - b);
  const result = [];
  sorted.forEach((p, i) => {
    if (i > 0 && p - sorted[i - 1] > 1) result.push('gap');
    result.push(p);
  });
  return result;
}

export default function Pagination({ page, size, totalElements, totalPages, onPage, onSize, noun = 'записей' }) {
  const from = totalElements === 0 ? 0 : page * size + 1;
  const to = Math.min((page + 1) * size, totalElements);

  return (
    <nav className="pagination" aria-label="Постраничная навигация">
      <span className="pagination-info">
        {totalElements === 0 ? 'Ничего не найдено' : `${from}–${to} из ${totalElements} ${noun}`}
      </span>

      <div className="pagination-controls">
        {onSize && (
          <label className="pagination-size">
            <span>Строк:</span>
            <select value={size} onChange={(e) => onSize(Number(e.target.value))}>
              {[20, 50, 100].map((n) => (
                <option key={n} value={n}>
                  {n}
                </option>
              ))}
            </select>
          </label>
        )}

        {totalPages > 1 && (
          <div className="pagination-pages">
            {pageWindow(page, totalPages).map((item, index) =>
              item === 'gap' ? (
                <span key={`gap-${index}`} className="pagination-gap" aria-hidden="true">
                  …
                </span>
              ) : (
                <button
                  key={item}
                  type="button"
                  className={`pagination-page ${item === page ? 'is-current' : ''}`}
                  aria-current={item === page ? 'page' : undefined}
                  onClick={() => onPage(item)}
                >
                  {item + 1}
                </button>
              )
            )}
            <button
              type="button"
              className="pagination-page pagination-next"
              aria-label="Следующая страница"
              disabled={page >= totalPages - 1}
              onClick={() => onPage(page + 1)}
            >
              →
            </button>
          </div>
        )}
      </div>
    </nav>
  );
}

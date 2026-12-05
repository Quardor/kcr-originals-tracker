import './ImportSessionView.css';

/**
 * Список кодов KCR бейджами: не больше 20 штук; «показать все N»
 * переключает таблицу строк ниже на фильтр этого действия (onShowAll).
 */
export default function CodesList({ title, codes, total, onShowAll }) {
  if (!codes?.length) return null;
  const totalCodes = total ?? codes.length;
  const shown = codes.slice(0, 20);
  return (
    <div className="codes-list">
      <h4>
        {title} — {totalCodes}
      </h4>
      <span className="codes-items">
        {shown.map((code, index) => (
          <span key={`${code}-${index}`} className="badge badge-code">{code}</span>
        ))}
        {totalCodes > shown.length && (
          <button type="button" className="link-button" onClick={onShowAll}>
            показать все {totalCodes}
          </button>
        )}
      </span>
    </div>
  );
}

/** Сортируемая ячейка заголовка таблицы: клик вызывает onSort(field), стрелка показывает направление. */
export default function SortableTh({ field, sortBy, sortDir, onSort, children }) {
  const active = sortBy === field;
  return (
    <th
      className="th-sortable"
      aria-sort={active ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none'}
      onClick={() => onSort(field)}
    >
      {children}
      {active && <span className="sort-arrow">{sortDir === 'asc' ? ' ↑' : ' ↓'}</span>}
    </th>
  );
}

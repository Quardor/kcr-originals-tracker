import { useState } from 'react';
import { exportXlsx, prioritize } from '../../api/ai';
import { errorMessage } from '../../api/errors';
import { dynamicsCategoryLabel } from '../../labels';
import { ErrorBox, SortableTh, Spinner } from '../../components/ui';
import { useSortedRows } from './CallListTable';
import './PrioritizePanel.css';

/**
 * UC-3: приоритетная выборка (админ). Свободный запрос → структурированные критерии
 * + детерминированный список с баллами и обоснованием. Список — предложение:
 * закрепить его в списке на обзвон админ может здесь же через onPin.
 */

const CRITERIA_CHIPS = [
  { key: 'minUntransferredPercent', label: (value) => `непередано ≥ ${value}%` },
  { key: 'maxUntransferredPercent', label: (value) => `непередано ≤ ${value}%` },
  { key: 'inWork', label: (value) => (value ? 'в работе' : 'не в работе') },
  { key: 'assigned', label: (value) => (value ? 'есть ответственный' : 'без ответственного') },
  { key: 'nextContactOverdue', label: () => 'контакт просрочен' },
  { key: 'hasDebt', label: (value) => (value ? 'есть долг' : 'без долга') },
];

export default function PrioritizePanel({ onPin, pinning }) {
  const [prompt, setPrompt] = useState('');
  const [limit, setLimit] = useState(20);
  const [loading, setLoading] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [error, setError] = useState(null);
  const [result, setResult] = useState(null);

  const { sorted, sortBy, sortDir, toggleSort } = useSortedRows(result?.items ?? []);

  const run = async (event) => {
    event.preventDefault();
    if (!prompt.trim() || loading) return;
    setLoading(true);
    setError(null);
    setResult(null); // при неудаче ниже не должна оставаться выборка прошлого запроса
    try {
      setResult(await prioritize({ prompt: prompt.trim(), limit }));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  };

  const criteriaChips = () => {
    if (!result?.criteria) return [];
    const chips = [];
    const criteria = result.criteria;
    for (const chip of CRITERIA_CHIPS) {
      const value = criteria[chip.key];
      if (value !== null && value !== undefined && value !== false) chips.push(chip.label(value));
    }
    for (const type of criteria.clientTypes ?? []) chips.push(`тип: ${type}`);
    for (const type of criteria.excludeClientTypes ?? []) chips.push(`исключить: ${type}`);
    for (const category of criteria.dynamicsCategories ?? []) chips.push(`динамика: ${dynamicsCategoryLabel(category)}`);
    return chips;
  };

  const download = async () => {
    if (!result) return;
    setExporting(true);
    try {
      await exportXlsx(
        {
          kind: 'table',
          table: {
            title: 'Приоритетная выборка',
            columns: ['Код KCR', 'Организация', 'Балл', 'Непередано, %', 'Обоснование'],
            rows: result.items.map((item) => [
              item.kcrCode,
              item.organizationName,
              item.score,
              item.untransferredPercent ?? '',
              (item.reasons ?? []).join('; '),
            ]),
          },
        },
        'prioritization.xlsx',
      );
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setExporting(false);
    }
  };

  return (
    <>
      <form className="card" onSubmit={run}>
        <label className="field">
          <span>Кого обзвонить</span>
          <textarea
            value={prompt}
            onChange={(event) => setPrompt(event.target.value)}
            placeholder="Например: не VIP, непередано больше 25% документов, ещё не в работе — сначала самые запущенные"
            rows={3}
          />
        </label>
        <div className="prioritize-controls">
          <label className="prioritize-limit">
            Показать:
            <select value={limit} onChange={(event) => setLimit(Number(event.target.value))}>
              <option value={10}>10</option>
              <option value={20}>20</option>
              <option value={50}>50</option>
            </select>
          </label>
          <button type="submit" className="btn btn-primary" disabled={loading || !prompt.trim()}>
            Подобрать
          </button>
        </div>
        <p className="hint">
          Опишите словами, кого нужно обзвонить — помощник превратит описание в критерии
          и оценит приоритет каждого клиента
        </p>
      </form>

      <ErrorBox message={error} />
      {loading && <Spinner label="Формирую выборку…" />}

      {result && !loading && (
        <>
          <div className="card">
            <h2>Критерии выборки</h2>
            <div className="chips">
              {criteriaChips().map((chip) => <span key={chip} className="chip chip-static">{chip}</span>)}
              {criteriaChips().length === 0 && <span className="muted">без ограничений</span>}
            </div>
            {result.explanation && <p className="prioritize-explanation">{result.explanation}</p>}
            {result.truncated && (
              <p className="hint">Лимит сканирования достигнут: выборка сделана по первым {result.scanned} клиентам.</p>
            )}
          </div>

          <div className="table-card">
            <div className="table-card-head">
              <h2>Приоритетная выборка · {result.items.length}</h2>
              <div className="table-card-head-actions">
                <button
                  type="button"
                  className="btn"
                  onClick={download}
                  disabled={exporting || result.items.length === 0}
                >
                  Экспорт в xlsx
                </button>
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={pinning || result.items.length === 0}
                  onClick={() => onPin(result)}
                >
                  {pinning ? 'Закрепляем…' : `Составить список (${result.items.length} клиентов)`}
                </button>
              </div>
            </div>
            {result.items.length === 0 ? (
              <div className="table-empty">Подходящих клиентов не найдено.</div>
            ) : (
              <div className="table-wrap">
                <table className="table">
                  <thead>
                    <tr>
                      <th>#</th>
                      <SortableTh field="organizationName" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                        Клиент
                      </SortableTh>
                      <SortableTh field="score" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                        Балл
                      </SortableTh>
                      <SortableTh field="untransferredPercent" sortBy={sortBy} sortDir={sortDir} onSort={toggleSort}>
                        Непередано, %
                      </SortableTh>
                      <th>Обоснование</th>
                    </tr>
                  </thead>
                  <tbody>
                    {sorted.map((item, index) => (
                      <tr key={item.kcrCode}>
                        <td>{index + 1}</td>
                        <td className="cell-wide">
                          <div className="cell-stack">
                            <span>{item.organizationName}</span>
                            <span className="cell-code">{item.kcrCode}</span>
                          </div>
                        </td>
                        <td><span className="prioritize-score">{item.score}</span></td>
                        <td>{item.untransferredPercent ?? '—'}</td>
                        <td className="prioritize-reasons">{(item.reasons ?? []).join('; ') || '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </div>
        </>
      )}
    </>
  );
}

import { useRef, useState } from 'react';
import { prioritize } from '../../api/ai';
import { errorMessage } from '../../api/errors';
import { dynamicsCategoryLabel } from '../../labels';
import { ErrorBox, Spinner } from '../../components/ui';
import { CLIENT_TYPE_LABELS } from './CallListFilters';
import './PrioritizePanel.css';

/**
 * UC-3: отбор по описанию (админ). Свободный запрос → структурированные критерии
 * выборки; сам список строится общим конвейером предпросмотра на странице
 * (onCriteria), поэтому панель показывает только условия.
 *
 * Состояние панели (текст, загрузка, ошибка, условия) по умолчанию внутреннее, но
 * страница может поднять его наверх (props state + onStateChange), чтобы оно
 * переживало размонтирование вкладки «Составить список».
 */

/** Пустое состояние панели: им же страница сбрасывает форму после закрепления списка. */
export const EMPTY_PRIORITIZE_STATE = {
  prompt: '',
  loading: false,
  error: null,
  criteria: null,
  noCriteria: false,
};

/** null/undefined и пустой массив значения не несут — критерий не применяется. */
const hasValue = (value) =>
  value !== null && value !== undefined && !(Array.isArray(value) && value.length === 0);

/** Все ключи без значения: такой предпросмотр вернул бы всю базу — считаем ответ пустым. */
const criteriaAreEmpty = (criteria) => !criteria || !Object.values(criteria).some(hasValue);

const clientTypeLabel = (type) => CLIENT_TYPE_LABELS[type] ?? type;

/** Чипы карточки критериев: по одному на каждый присутствующий ключ, включая false. */
const criteriaChips = (criteria) => {
  const chips = [];
  for (const type of criteria.clientTypes ?? []) chips.push(`Тип клиента: ${clientTypeLabel(type)}`);
  for (const type of criteria.excludeClientTypes ?? []) chips.push(`Кроме типа: ${clientTypeLabel(type)}`);
  for (const category of criteria.dynamicsCategories ?? []) {
    chips.push(`Категория динамики: ${dynamicsCategoryLabel(category)}`);
  }
  if (hasValue(criteria.minUntransferredPercent)) chips.push(`Непередано: от ${criteria.minUntransferredPercent}%`);
  if (hasValue(criteria.maxUntransferredPercent)) chips.push(`Непередано: до ${criteria.maxUntransferredPercent}%`);
  if (hasValue(criteria.hasDebt)) chips.push(criteria.hasDebt ? 'С долгом' : 'Без долга');
  if (hasValue(criteria.inWork)) chips.push(criteria.inWork ? 'В работе' : 'Не в работе');
  if (hasValue(criteria.assigned)) chips.push(criteria.assigned ? 'Есть ответственный' : 'Без ответственного');
  if (hasValue(criteria.nextContactOverdue)) {
    chips.push(criteria.nextContactOverdue ? 'Контакт просрочен или сегодня' : 'Контакт не просрочен');
  }
  return chips;
};

export default function PrioritizePanel({ onCriteria, onReset, state, onStateChange }) {
  const [internal, setInternal] = useState(EMPTY_PRIORITIZE_STATE);
  const snapshot = state ?? internal;
  const { prompt, loading, error, criteria, noCriteria } = snapshot;

  // Единая точка изменения состояния: под контролем страницы — наружу, иначе — внутрь
  const patch = (partial) =>
    onStateChange ? onStateChange(partial) : setInternal((prev) => ({ ...prev, ...partial }));

  // Счётчик запусков подбора: правка текста обесценивает ответ, летящий в полёте
  const runRef = useRef(0);

  const changePrompt = (value) => {
    patch({ prompt: value });
    runRef.current += 1; // ответ текущего запроса больше не актуален
    // Правка описания обесценивает условия: карточка закрывается, предпросмотр страницы сбрасывается
    if (criteria || noCriteria) {
      patch({ criteria: null, noCriteria: false });
      if (criteria) onReset();
    }
  };

  const run = async (event) => {
    event.preventDefault();
    if (!prompt.trim() || loading) return;
    const runId = ++runRef.current;
    patch({ loading: true, error: null, criteria: null, noCriteria: false });
    try {
      const { criteria: next } = await prioritize({ prompt: prompt.trim() });
      if (runRef.current !== runId) return; // текст правили после отправки — ответ устарел
      if (criteriaAreEmpty(next)) {
        patch({ noCriteria: true }); // подсказка вместо предпросмотра
      } else {
        patch({ criteria: next });
        onCriteria(next);
      }
    } catch (err) {
      if (runRef.current === runId) patch({ error: errorMessage(err) });
    } finally {
      // В полёте всегда максимум один запрос, поэтому спиннер снимает и устаревший ответ
      patch({ loading: false });
    }
  };

  return (
    <>
      <form className="card" onSubmit={run}>
        <label className="field">
          <span>Кого обзвонить</span>
          <textarea
            value={prompt}
            onChange={(event) => changePrompt(event.target.value)}
            placeholder="Например: не VIP, непередано больше 25% документов, ещё не в работе"
            rows={3}
          />
        </label>
        <button
          type="submit"
          className="btn btn-primary prioritize-submit"
          disabled={loading || !prompt.trim()}
        >
          Подобрать
        </button>
        <p className="hint">
          Опишите словами, кого нужно обзвонить — помощник превратит описание в условия отбора
          и покажет всех подходящих клиентов
        </p>
        {noCriteria && !loading && (
          <p className="hint">Описание не дало условий отбора. Уточните, кого нужно обзвонить.</p>
        )}
      </form>

      <ErrorBox message={error} />
      {loading && <Spinner label="Помощник подбирает условия…" />}

      {criteria && !loading && (
        <div className="card">
          <h2>Критерии выборки</h2>
          <div className="chips">
            {criteriaChips(criteria).map((chip) => <span key={chip} className="chip chip-static">{chip}</span>)}
          </div>
        </div>
      )}
    </>
  );
}

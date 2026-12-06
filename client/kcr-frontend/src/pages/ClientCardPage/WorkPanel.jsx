import { useState } from 'react';
import { WORK_STAGES, WORK_STAGES_OPERATOR } from '../../labels';
import './WorkPanel.css';

/**
 * Управление работой с клиентом: взять в работу, сменить этап, переназначить ответственного.
 * Доступность действий зависит от роли и от того, чей это клиент (проверка на бэкенде — главная).
 */
export default function WorkPanel({ client, isAdmin, ownClient, users, busy, run, actions }) {
  const [stageDraft, setStageDraft] = useState('');
  const [assigneeDraft, setAssigneeDraft] = useState('');

  const stageOptions = isAdmin ? WORK_STAGES : ownClient ? WORK_STAGES_OPERATOR : [];
  const free = client.assigneeId == null;
  const foreign = !free && !isAdmin && !ownClient;

  if (!free && stageOptions.length === 0 && !foreign) return null;

  return (
    <section className="card work-panel">
      <h3>Работа с клиентом</h3>

      {free && (
        <button
          type="button"
          className="btn btn-primary btn-block"
          disabled={busy}
          onClick={() => run(() => actions.take(client.id))}
        >
          Взять в работу
        </button>
      )}

      {stageOptions.length > 0 && (
        <div className="work-panel-row">
          <select
            aria-label="Новый этап"
            value={stageDraft}
            onChange={(e) => setStageDraft(e.target.value)}
          >
            <option value="">Сменить этап…</option>
            {stageOptions.map((s) => (
              <option key={s.value} value={s.value}>{s.label}</option>
            ))}
          </select>
          <button
            type="button"
            className="btn"
            disabled={busy || !stageDraft}
            onClick={() =>
              run(async () => {
                await actions.setStage(client.id, { stage: stageDraft });
                setStageDraft('');
              })
            }
          >
            Сменить
          </button>
        </div>
      )}

      {isAdmin && users && (
        <>
          <div className="work-panel-row">
            <select
              aria-label="Ответственный"
              value={assigneeDraft}
              onChange={(e) => setAssigneeDraft(e.target.value)}
            >
              <option value="">Назначить ответственного…</option>
              {users.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.displayName} ({u.role === 'ADMIN' ? 'админ' : 'оператор'})
                </option>
              ))}
            </select>
            <button
              type="button"
              className="btn"
              disabled={busy || !assigneeDraft}
              onClick={() =>
                run(async () => {
                  await actions.assign(client.id, { assigneeId: Number(assigneeDraft) });
                  setAssigneeDraft('');
                })
              }
            >
              Назначить
            </button>
          </div>
          {!free && (
            <button
              type="button"
              className="btn btn-ghost btn-sm work-panel-release"
              disabled={busy}
              onClick={() => run(() => actions.assign(client.id, { assigneeId: null }))}
            >
              Освободить клиента
            </button>
          )}
        </>
      )}

      {foreign && (
        <p className="hint">
          Клиент у другого оператора — смену этапа и переназначение делает администратор.
        </p>
      )}
    </section>
  );
}

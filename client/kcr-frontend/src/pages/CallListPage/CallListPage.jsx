import { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { clearCallList, fetchCallList, generateCallList, previewCallList } from '../../api/worklist';
import { takeClient } from '../../api/clients';
import { errorMessage } from '../../api/errors';
import { useAuth } from '../../auth/AuthContext';
import { DynamicsBadge, ErrorBox, PageHeader, Spinner, StageBadge, Tabs } from '../../components/ui';
import { DYNAMICS_CATEGORY_LABELS, formatDateTime } from '../../labels';
import './CallListPage.css';

const CLIENT_TYPES = [
  { value: '', label: 'Любой' },
  { value: 'VIP', label: 'VIP' },
  { value: 'TECH_PARTNER', label: 'Техпартнёр' },
  { value: 'WORKS_VIA_MP', label: 'Через МП' },
  { value: 'NEWCOMER', label: 'Новичок' },
];

// Значение фильтра; onChange вызывается при каждом изменении (сброс устаревшего предпросмотра).
function useFilterValue(initialValue, onChange) {
  const [value, setValue] = useState(initialValue);
  const set = useCallback((next) => {
    setValue(next);
    onChange();
  }, [onChange]);
  return [value, set];
}

export default function CallListPage() {
  const { user, isAdmin } = useAuth();

  // Режим просмотра для админа: 'list' (закреплённый список) или 'compose' (составление / предпросмотр)
  const [activeTab, setActiveTab] = useState('list');

  // Данные закреплённого списка
  const [callList, setCallList] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);

  // Предпросмотр
  const [previewClients, setPreviewClients] = useState(null);

  // Фильтры для составления списка (админ). Любое изменение сбрасывает предпросмотр:
  // закрепить можно только тот список, который админ реально видел.
  const [hasDebt, setHasDebt] = useFilterValue(true, setPreviewClients);
  const [minDebt, setMinDebt] = useFilterValue(1, setPreviewClients);
  const [minUntransferredPercent, setMinUntransferredPercent] = useFilterValue(5.0, setPreviewClients);
  const [maxUntransferredPercent, setMaxUntransferredPercent] = useState('');
  const [lowDynamics, setLowDynamics] = useFilterValue(true, setPreviewClients);
  const [dynamicsCategory, setDynamicsCategory] = useFilterValue('', setPreviewClients);
  const [clientType, setClientType] = useFilterValue('', setPreviewClients);
  const [search, setSearch] = useFilterValue('', setPreviewClients);

  const [previewLoading, setPreviewLoading] = useState(false);
  const [generating, setGenerating] = useState(false);

  // Действие взятия в работу
  const [takingClientId, setTakingClientId] = useState(null);

  const navigate = useNavigate();

  const loadActiveCallList = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchCallList();
      setCallList(data);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    loadActiveCallList();
  }, [loadActiveCallList]);

  // Запуск предпросмотра
  const handlePreview = async (e) => {
    if (e) e.preventDefault();
    setPreviewLoading(true);
    setError(null);
    setSuccessMessage(null);
    try {
      const filters = {
        hasDebt,
        minDebt: minDebt ? Number(minDebt) : null,
        minUntransferredPercent: minUntransferredPercent !== '' ? Number(minUntransferredPercent) : null,
        maxUntransferredPercent: maxUntransferredPercent !== '' ? Number(maxUntransferredPercent) : null,
        lowDynamics,
        dynamicsCategory: dynamicsCategory || null,
        clientType: clientType || null,
        search: search.trim() || null,
      };
      const result = await previewCallList(filters);
      setPreviewClients(result);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setPreviewLoading(false);
    }
  };

  // Закрепить полученный список для всех операторов
  const handleGenerate = async () => {
    if (previewClients && previewClients.length === 0) return;
    setGenerating(true);
    setError(null);
    setSuccessMessage(null);
    try {
      const payload = {
        hasDebt,
        minDebt: minDebt ? Number(minDebt) : null,
        minUntransferredPercent: minUntransferredPercent !== '' ? Number(minUntransferredPercent) : null,
        maxUntransferredPercent: maxUntransferredPercent !== '' ? Number(maxUntransferredPercent) : null,
        lowDynamics,
        dynamicsCategory: dynamicsCategory || null,
        clientType: clientType || null,
        search: search.trim() || null,
      };
      const summary = await generateCallList(payload);
      setCallList(summary);
      setPreviewClients(null);
      setActiveTab('list');
      setSuccessMessage(
        `Список на обзвон успешно составлен и закреплён для всех операторов! Клиентов в списке: ${summary.totalClients}`
      );
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setGenerating(false);
    }
  };

  // Очистить список
  const handleClear = async () => {
    if (!window.confirm('Вы уверены, что хотите очистить закреплённый список на обзвон?')) {
      return;
    }
    setError(null);
    setSuccessMessage(null);
    try {
      await clearCallList();
      setCallList({ totalClients: 0, clients: [] });
      setSuccessMessage('Закреплённый список на обзвон очищен.');
    } catch (err) {
      setError(errorMessage(err));
    }
  };

  // Взятие клиента в работу оператором
  const handleTakeClient = async (clientId) => {
    setTakingClientId(clientId);
    setError(null);
    try {
      await takeClient(clientId);
      navigate(`/clients/${clientId}`);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setTakingClientId(null);
    }
  };

  return (
    <div className="page">
      <PageHeader
        title="Подбор клиентов"
        subtitle="Единый пул клиентов для работы операторов: закрепляется администратором по долгу, доле непереданных и динамике"
      />

      {isAdmin && (
        <Tabs
          label="Режим подбора"
          active={activeTab}
          onChange={setActiveTab}
          items={[
            { key: 'list', label: 'Закреплённый список', count: callList?.totalClients ?? 0 },
            { key: 'compose', label: 'Составить список' },
          ]}
        />
      )}

      <ErrorBox message={error} />

      {successMessage && (
        <div className="success-box" role="status">
          ✓ {successMessage}
        </div>
      )}

      {/* Вкладка 1: Закреплённый список для всех операторов */}
      {activeTab === 'list' && (
        <>
          <div className="call-list-meta">
            <div>
              <strong>Единый закреплённый список на обзвон</strong>
              {callList?.updatedAt && (
                <span className="muted call-list-updated">
                  Составлен: {callList.updatedByUsername ?? 'администратором'} ({formatDateTime(callList.updatedAt)})
                </span>
              )}
            </div>
            <div className="call-list-meta-actions">
              <span className="preview-badge">Всего клиентов: {callList?.totalClients ?? 0}</span>
              {isAdmin && (callList?.totalClients ?? 0) > 0 && (
                <button type="button" className="btn btn-ghost btn-sm" onClick={handleClear}>
                  Очистить список
                </button>
              )}
            </div>
          </div>

          {loading ? (
            <Spinner label="Загрузка списка на обзвон…" />
          ) : (
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th>Клиент / ИНН</th>
                    <th>Всего док.</th>
                    <th>Не передано</th>
                    <th>% долга</th>
                    <th>Динамика</th>
                    <th>Этап</th>
                    <th>Ответственный</th>
                    <th>Действие</th>
                  </tr>
                </thead>
                <tbody>
                  {callList?.clients?.length === 0 ? (
                    <tr>
                      <td colSpan={8} className="table-empty">
                        {isAdmin
                          ? 'Список на обзвон ещё не закреплён. Перейдите на вкладку «Составить список», чтобы отфильтровать и закрепить клиентов.'
                          : 'Список на обзвон ещё не составлен администратором.'}
                      </td>
                    </tr>
                  ) : (
                    callList?.clients?.map((client) => {
                      const isAssignedToMe = client.assigneeId != null && client.assigneeId === user?.id;
                      const isFree = client.assigneeId == null;

                      return (
                        <tr key={client.clientId}>
                          <td className="cell-wide">
                            <div className="cell-stack">
                              <Link className="client-name" to={`/clients/${client.clientId}`}>
                                {client.organizationName ?? client.kcrCode}
                              </Link>
                              <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                            </div>
                          </td>
                          <td>{client.totalDocuments ?? '—'}</td>
                          <td>
                            <strong>{client.notTransferredDocuments}</strong>
                          </td>
                          <td>
                            {client.percentNotTransferred != null ? `${client.percentNotTransferred}%` : '—'}
                          </td>
                          <td>
                            <DynamicsBadge category={client.dynamicsCategory} />
                          </td>
                          <td>
                            <StageBadge stage={client.stage} />
                          </td>
                          <td>
                            {client.assigneeUsername ? (
                              <span className={isAssignedToMe ? 'badge badge-ok' : ''}>
                                {client.assigneeUsername}
                              </span>
                            ) : (
                              <span className="muted">Свободен</span>
                            )}
                          </td>
                          <td>
                            {isFree ? (
                              <button
                                type="button"
                                className="btn btn-sm btn-primary"
                                disabled={takingClientId === client.clientId}
                                onClick={() => handleTakeClient(client.clientId)}
                              >
                                {takingClientId === client.clientId ? 'Берём…' : 'Взять в работу'}
                              </button>
                            ) : isAssignedToMe ? (
                              <span className="muted">В вашей работе</span>
                            ) : (
                              <span className="muted">—</span>
                            )}
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}

      {/* Вкладка 2: Составление списка администратором (фильтры + предпросмотр + кнопка закрепления) */}
      {isAdmin && activeTab === 'compose' && (
        <div className="card">
          <h2>Фильтры составления списка на обзвон</h2>
          <p className="page-hint">
            Настройте критерии отбора. Список фильтруется по долговой информации (наличие долга),
            минимальному проценту непереданных документов (порог ТЗ 5%) и признаку низкой динамики.
          </p>

          <form onSubmit={handlePreview} className="call-list-form">
            <div className="call-list-filters">
              {/* Долговая информация */}
              <div>
                <label className="checkbox-label">
                  <input
                    type="checkbox"
                    checked={hasDebt}
                    onChange={(e) => setHasDebt(e.target.checked)}
                  />
                  <strong>Только с долгом</strong>
                </label>
                <div className="call-list-subfield">
                  <label>Мин. долг (документов)</label>
                  <input
                    type="number"
                    min="0"
                    className="input"
                    value={minDebt}
                    onChange={(e) => setMinDebt(e.target.value)}
                  />
                </div>
              </div>

              {/* Процент непереданных */}
              <div>
                <label>Мин. % непереданных</label>
                <input
                  type="number"
                  step="0.1"
                  min="0"
                  max="100"
                  className="input"
                  value={minUntransferredPercent}
                  onChange={(e) => setMinUntransferredPercent(e.target.value)}
                  placeholder="5.0"
                />
                <span className="muted call-list-note">
                  Порог ТЗ: от 5% (новички с риском включаются всегда)
                </span>
              </div>

              {/* Динамика */}
              <div>
                <label className="checkbox-label">
                  <input
                    type="checkbox"
                    checked={lowDynamics}
                    onChange={(e) => setLowDynamics(e.target.checked)}
                  />
                  <strong>Динамика низкая</strong>
                </label>
                <div className="call-list-subfield">
                  <label>Категория динамики</label>
                  <select
                    className="input"
                    value={dynamicsCategory}
                    onChange={(e) => setDynamicsCategory(e.target.value)}
                  >
                    <option value="">Любая категория</option>
                    {Object.entries(DYNAMICS_CATEGORY_LABELS).map(([val, lbl]) => (
                      <option key={val} value={val}>
                        {lbl}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              {/* Дополнительные фильтры */}
              <div>
                <label>Тип клиента</label>
                <select
                  className="input"
                  value={clientType}
                  onChange={(e) => setClientType(e.target.value)}
                >
                  {CLIENT_TYPES.map((t) => (
                    <option key={t.value} value={t.value}>
                      {t.label}
                    </option>
                  ))}
                </select>
              </div>

              <div>
                <label>Поиск (KCR / ИНН / Организация)</label>
                <input
                  type="text"
                  className="input"
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  placeholder="Название или код…"
                />
              </div>
            </div>

            <div className="call-list-submit">
              <button type="submit" className="btn btn-primary" disabled={previewLoading}>
                {previewLoading ? 'Загрузка предпросмотра…' : 'Предпросмотр списка'}
              </button>

              {previewClients && (
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={generating || previewClients.length === 0}
                  onClick={handleGenerate}
                >
                  {generating ? 'Закрепляем…' : `Составить список (${previewClients.length} клиентов)`}
                </button>
              )}
            </div>
          </form>

          {/* Таблица предпросмотра */}
          {previewLoading && <Spinner label="Формирование предпросмотра списка…" />}

          {previewClients && !previewLoading && (
            <div className="call-list-preview">
              <div className="call-list-preview-head">
                <h3>Результаты предпросмотра ({previewClients.length} клиентов)</h3>
                <button
                  type="button"
                  className="btn btn-primary"
                  disabled={generating || previewClients.length === 0}
                  onClick={handleGenerate}
                >
                  {generating ? 'Закрепляем…' : 'Составить и закрепить список для всех операторов'}
                </button>
              </div>

              <div className="table-wrap">
                <table className="table">
                  <thead>
                    <tr>
                      <th>Клиент / ИНН</th>
                      <th>Всего док.</th>
                      <th>Не передано (долг)</th>
                      <th>% непереданных</th>
                      <th>Динамика</th>
                      <th>Текущий этап</th>
                      <th>Ответственный</th>
                    </tr>
                  </thead>
                  <tbody>
                    {previewClients.length === 0 ? (
                      <tr>
                        <td colSpan={7} className="table-empty">
                          По выбранным фильтрам клиенты не найдены. Попробуйте ослабить критерии фильтрации.
                        </td>
                      </tr>
                    ) : (
                      previewClients.map((client) => (
                        <tr key={client.clientId}>
                          <td className="cell-wide">
                            <div className="cell-stack">
                              <Link className="client-name" to={`/clients/${client.clientId}`}>
                                {client.organizationName ?? client.kcrCode}
                              </Link>
                              <span className="cell-code">{client.kcrCode} · {client.inn}</span>
                            </div>
                          </td>
                          <td>{client.totalDocuments ?? '—'}</td>
                          <td>
                            <strong>{client.notTransferredDocuments}</strong>
                          </td>
                          <td>
                            {client.percentNotTransferred != null ? `${client.percentNotTransferred}%` : '—'}
                          </td>
                          <td>
                            <DynamicsBadge category={client.dynamicsCategory} />
                          </td>
                          <td>
                            <StageBadge stage={client.stage} />
                          </td>
                          <td>{client.assigneeUsername ?? <span className="muted">Свободен</span>}</td>
                        </tr>
                      ))
                    )}
                  </tbody>
                </table>
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
}

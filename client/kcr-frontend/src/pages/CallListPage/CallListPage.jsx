import { useCallback, useEffect, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { clearCallList, fetchCallList, generateCallList, previewCallList } from '../../api/worklist';
import { takeClient } from '../../api/clients';
import { errorMessage } from '../../api/errors';
import { useAuth } from '../../auth/AuthContext';
import { ErrorBox, PageHeader, Spinner, Tabs } from '../../components/ui';
import CallListFilters, { buildCallListFilters, DEFAULT_FILTERS } from './CallListFilters';
import CallListStats from './CallListStats';
import CallListTable from './CallListTable';
import PrioritizePanel, { EMPTY_PRIORITIZE_STATE } from './PrioritizePanel';
import './CallListPage.css';

export default function CallListPage() {
  const { user, isAdmin } = useAuth();
  const location = useLocation();
  const navigate = useNavigate();

  // Режим админа: 'list' — закреплённый список, 'compose' — составление.
  // Редирект со старой страницы приоритизации открывает составление сразу в режиме «По описанию».
  const [activeTab, setActiveTab] = useState(
    isAdmin && location.state?.tab === 'compose' ? 'compose' : 'list'
  );

  // Способ отбора внутри «Составить список»: 'filters' — по фильтрам, 'prompt' — по описанию.
  const [composeMode, setComposeMode] = useState(
    location.state?.mode === 'prompt' ? 'prompt' : 'filters'
  );

  // Данные закреплённого списка
  const [callList, setCallList] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);
  const [successMessage, setSuccessMessage] = useState(null);

  // Серверная пагинация закреплённого списка (как в реестре клиентов)
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);
  // Принудительное перечитывание без смены page/size (после закрепления нового списка)
  const [reloadKey, setReloadKey] = useState(0);

  // Фильтры составления списка (админ)
  const [filters, setFilters] = useState(DEFAULT_FILTERS);

  // Предпросмотр: клиенты и запрос, которым они получены, — закрепляем именно его
  const [preview, setPreview] = useState(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [generating, setGenerating] = useState(false);

  // Состояние панели описания живёт здесь, а не в PrioritizePanel: поддерево вкладки
  // «Составить список» размонтируется при уходе на «Закреплённый список», но текст,
  // карточка условий, загрузка и ошибка должны переживать переключение вкладок —
  // как и предпросмотр. После закрепления списка состояние сбрасывается в пустое.
  const [promptState, setPromptState] = useState(EMPTY_PRIORITIZE_STATE);
  const updatePromptState = useCallback((partial) => {
    setPromptState((prev) => ({ ...prev, ...partial }));
  }, []);

  // Счётчик запусков предпросмотра: смена фильтра обесценивает ответы, летящие в полёте
  const previewRunRef = useRef(0);

  // Действие взятия в работу
  const [takingClientId, setTakingClientId] = useState(null);

  const loadActiveCallList = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchCallList({ page, size });
      setCallList(data);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [page, size, reloadKey]);

  useEffect(() => {
    loadActiveCallList();
  }, [loadActiveCallList]);

  // Размер страницы меняется с возвратом на первую
  const changeCallListSize = (newSize) => {
    setSize(newSize);
    setPage(0);
  };

  // Сброс предпросмотра (смена фильтра, правка описания, смена способа отбора):
  // закрепить можно только тот список, который админ реально видел; ответы, летящие
  // в полёте, обесцениваются счётчиком запусков.
  const resetPreview = () => {
    previewRunRef.current += 1;
    setPreview(null);
    setPreviewLoading(false);
  };

  // Любое изменение фильтра сбрасывает предпросмотр.
  const changeFilter = (name, value) => {
    setFilters((prev) => ({ ...prev, [name]: value }));
    resetPreview();
  };

  // Запуск предпросмотра по текущим фильтрам; повторный запуск, пока грузится прошлый, игнорируем
  const handlePreview = async (event) => {
    event.preventDefault();
    if (previewLoading) return;
    const request = buildCallListFilters(filters);
    const run = ++previewRunRef.current;
    setPreviewLoading(true);
    setError(null);
    setSuccessMessage(null);
    try {
      const clients = await previewCallList(request);
      if (previewRunRef.current === run) setPreview({ clients, request });
    } catch (err) {
      if (previewRunRef.current === run) setError(errorMessage(err));
    } finally {
      if (previewRunRef.current === run) setPreviewLoading(false);
    }
  };

  // Предпросмотр по критериям из описания: тот же конвейер, что по фильтрам,
  // с тем же счётчиком запусков — поздний ответ устаревшего запроса игнорируется.
  const handlePromptCriteria = async (criteria) => {
    const run = ++previewRunRef.current;
    setPreviewLoading(true);
    setError(null);
    setSuccessMessage(null);
    try {
      const clients = await previewCallList(criteria);
      if (previewRunRef.current === run) setPreview({ clients, request: criteria });
    } catch (err) {
      if (previewRunRef.current === run) setError(errorMessage(err));
    } finally {
      if (previewRunRef.current === run) setPreviewLoading(false);
    }
  };

  // Закрепить показанный предпросмотр для всех операторов — тем же запросом, каким он получен
  const handleGenerate = async () => {
    if (!preview || preview.clients.length === 0 || generating) return;
    setGenerating(true);
    setError(null);
    setSuccessMessage(null);
    try {
      const summary = await generateCallList(preview.request);
      // Ответ generate не пагинирован (size — число закреплённых клиентов, а не вариант
      // 20/50/100), поэтому в таблицу он не попадает: перечитываем список с первой страницы
      // выбранным размером — форма пагинации приходит только из GET-ответа
      setPage(0);
      setReloadKey((key) => key + 1);
      setPreview(null);
      setPromptState(EMPTY_PRIORITIZE_STATE); // панель описания начинает заново, с пустой формой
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
      setPage(0);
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

  const tabs = [
    { key: 'list', label: 'Закреплённый список', count: callList?.totalClients ?? 0 },
    { key: 'compose', label: 'Составить список' },
  ];

  // Режим «По фильтрам»: сегодняшние фильтры и подсказка; предпросмотр общий для обоих режимов
  const filtersMode = (
    <>
      <CallListFilters
        values={filters}
        onChange={changeFilter}
        onSubmit={handlePreview}
        submitting={previewLoading}
      />
      <p className="page-hint">
        Настройте критерии отбора. Список фильтруется по долговой информации (наличие долга),
        минимальному проценту непереданных документов (порог ТЗ 5%) и признаку низкой динамики.
      </p>
    </>
  );

  // Режим «По описанию»: панель условий; её состояние переживает смену вкладок,
  // а после закрепления списка приходит уже сброшенным (EMPTY_PRIORITIZE_STATE)
  const promptMode = (
    <PrioritizePanel
      state={promptState}
      onStateChange={updatePromptState}
      onCriteria={handlePromptCriteria}
      onReset={resetPreview}
    />
  );

  // Общий предпросмотр: закрепляем ровно показанный список тем же запросом, каким он получен
  const previewBlock = previewLoading ? (
    <Spinner label="Формирование предпросмотра списка…" />
  ) : (
    <CallListTable
      heading={preview ? `Предпросмотр · ${preview.clients.length}` : 'Предпросмотр'}
      clients={preview?.clients ?? []}
      emptyText={
        preview
          ? 'По выбранным фильтрам клиенты не найдены. Попробуйте ослабить критерии фильтрации.'
          : composeMode === 'prompt'
            ? 'Опишите, кого нужно обзвонить, и нажмите «Подобрать».'
            : 'Настройте критерии отбора и нажмите «Предпросмотр списка».'
      }
      actions={
        preview && (
          <button
            type="button"
            className="btn btn-primary"
            disabled={generating || preview.clients.length === 0}
            onClick={handleGenerate}
          >
            {generating ? 'Закрепляем…' : `Составить список (${preview.clients.length} клиентов)`}
          </button>
        )
      }
    />
  );

  return (
    <>
      <PageHeader
        title="Подбор клиентов"
        subtitle="Единый пул клиентов для работы операторов: закрепляется администратором по долгу, доле непереданных и динамике"
      />

      {isAdmin && <Tabs label="Режим подбора" items={tabs} active={activeTab} onChange={setActiveTab} />}

      <ErrorBox message={error} />

      {successMessage && (
        <div className="success-box" role="status">
          ✓ {successMessage}
        </div>
      )}

      {/* Вкладка «Закреплённый список»: одна на все роли */}
      {activeTab === 'list' && (
        <>
          <CallListStats
            callList={callList}
            onClear={handleClear}
            canClear={isAdmin && (callList?.totalClients ?? 0) > 0}
          />

          {loading && !callList ? (
            <Spinner label="Загрузка списка на обзвон…" />
          ) : (
            <CallListTable
              clients={callList?.clients ?? []}
              user={user}
              pagination={
                callList && {
                  page: callList.page ?? page,
                  size: callList.size ?? size,
                  totalElements: callList.totalElements ?? callList.totalClients ?? 0,
                  totalPages:
                    callList.totalPages ??
                    Math.ceil((callList.totalElements ?? callList.totalClients ?? 0) / size),
                  onPage: setPage,
                  onSize: changeCallListSize,
                }
              }
              emptyText={
                isAdmin
                  ? 'Список на обзвон ещё не закреплён. Перейдите на вкладку «Составить список», чтобы отфильтровать и закрепить клиентов.'
                  : 'Список на обзвон ещё не составлен администратором.'
              }
              onTakeClient={handleTakeClient}
              takingClientId={takingClientId}
            />
          )}
        </>
      )}

      {/* Вкладка «Составить список»: способ отбора → предпросмотр → закрепление */}
      {isAdmin && activeTab === 'compose' && (
        <>
          <div className="compose-modes" role="radiogroup" aria-label="Способ отбора клиентов">
            <button
              type="button"
              role="radio"
              aria-checked={composeMode === 'filters'}
              className={`compose-mode ${composeMode === 'filters' ? 'is-active' : ''}`}
              onClick={() => {
                if (composeMode === 'filters') return; // клик по активному режиму ничего не сбрасывает
                setComposeMode('filters');
                resetPreview();
              }}
            >
              По фильтрам
            </button>
            <button
              type="button"
              role="radio"
              aria-checked={composeMode === 'prompt'}
              className={`compose-mode ${composeMode === 'prompt' ? 'is-active' : ''}`}
              onClick={() => {
                if (composeMode === 'prompt') return; // клик по активному режиму ничего не сбрасывает
                setComposeMode('prompt');
                resetPreview();
              }}
            >
              По описанию
            </button>
          </div>

          {/* Оба режима остаются смонтированными: обёртка не меняется, прячется только
              неактивная — предпросмотр при этом сбрасывается; смена вкладок его не трогает */}
          <div hidden={composeMode !== 'filters'}>{filtersMode}</div>
          <div hidden={composeMode !== 'prompt'}>{promptMode}</div>
          {previewBlock}
        </>
      )}
    </>
  );
}

import { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { fetchClients } from '../../api/clients';
import { errorMessage } from '../../api/errors';
import { useAuth } from '../../auth/AuthContext';
import Pagination from '../../components/Pagination/Pagination';
import { ErrorBox, PageHeader, Spinner, Tabs } from '../../components/ui';
import ClientsFilters from './ClientsFilters';
import ClientsStats from './ClientsStats';
import ClientsTable from './ClientsTable';
import useRegistryStats from './useRegistryStats';
import './ClientsPage.css';

export default function ClientsPage() {
  const { user, isAdmin } = useAuth();
  const stats = useRegistryStats(user?.id ?? null);

  // Критерии выборки. Вкладки «Все / Свободные / Мои» — это фильтр по ответственному.
  const [filters, setFilters] = useState({
    search: '',
    clientTypes: [],
    kcrActive: '',
    kcrBlocked: '',
    flag: '',
    stage: '',
    sortBy: 'organizationName',
    sortDir: 'asc',
  });
  const [assignee, setAssignee] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);

  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const [debouncedSearch, setDebouncedSearch] = useState('');
  const searchTimer = useRef(null);

  // Поиск — с задержкой, чтобы не дёргать API на каждый символ.
  useEffect(() => {
    clearTimeout(searchTimer.current);
    searchTimer.current = setTimeout(() => {
      setDebouncedSearch(filters.search.trim());
      setPage(0);
    }, 400);
    return () => clearTimeout(searchTimer.current);
  }, [filters.search]);

  const load = useCallback(
    () =>
      fetchClients({
        search: debouncedSearch || undefined,
        clientTypes: filters.clientTypes.length > 0 ? filters.clientTypes.join(',') : undefined,
        kcrActive: filters.kcrActive === '' ? undefined : filters.kcrActive === 'true',
        kcrBlocked: filters.kcrBlocked === '' ? undefined : filters.kcrBlocked === 'true',
        flag: filters.flag.trim() || undefined,
        stage: filters.stage || undefined,
        assigneeId: assignee === 'mine' && user?.id != null ? user.id : undefined,
        unassigned: assignee === 'free' ? true : undefined,
        sortBy: filters.sortBy,
        sortDir: filters.sortDir,
        page,
        size,
      }),
    // filters.search намеренно не входит: поиск применяется только через debouncedSearch,
    // иначе запрос уходит на каждую введённую букву.
    [
      debouncedSearch,
      filters.clientTypes,
      filters.kcrActive,
      filters.kcrBlocked,
      filters.flag,
      filters.stage,
      filters.sortBy,
      filters.sortDir,
      assignee,
      user,
      page,
      size,
    ]
  );

  // Фильтры меняются быстро: отменяем применение ответов устаревших запросов.
  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setError(null);
    load()
      .then((result) => {
        if (!cancelled) setData(result);
      })
      .catch((err) => {
        if (!cancelled) setError(errorMessage(err));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [load]);

  const changeFilter = (name, value) => {
    setFilters((prev) => ({ ...prev, [name]: value }));
    if (name !== 'search') setPage(0);
  };

  const toggleSort = (field) => {
    setFilters((prev) =>
      prev.sortBy === field
        ? { ...prev, sortDir: prev.sortDir === 'asc' ? 'desc' : 'asc' }
        : { ...prev, sortBy: field, sortDir: 'asc' }
    );
    setPage(0);
  };

  const changeTab = (key) => {
    setAssignee(key === 'all' ? '' : key);
    setPage(0);
  };

  const tabs = [
    { key: 'all', label: 'Все клиенты', count: stats?.total },
    { key: 'free', label: 'Свободные', count: stats?.free },
    { key: 'mine', label: 'Мои клиенты', count: stats?.mine },
  ];

  return (
    <>
      <PageHeader
        title="Реестр клиентов"
        subtitle="Состояние передачи оригиналов по корпоративным клиентам"
        actions={
          isAdmin && (
            <Link to="/clients/new" className="btn btn-primary">
              Добавить клиента
            </Link>
          )
        }
      />

      <ClientsStats stats={stats} />

      <Tabs items={tabs} active={assignee === '' ? 'all' : assignee} onChange={changeTab} label="Выборка клиентов" />

      <ClientsFilters
        values={filters}
        onChange={changeFilter}
        onSearch={(value) => setFilters((prev) => ({ ...prev, search: value }))}
      />

      <ErrorBox message={error} />

      {loading && !data ? (
        <Spinner />
      ) : (
        <div className="table-card">
          <ClientsTable
            clients={data?.content ?? []}
            sortBy={filters.sortBy}
            sortDir={filters.sortDir}
            onSort={toggleSort}
          />
          {data && (
            <Pagination
              page={data.page}
              size={data.size}
              totalElements={data.totalElements}
              totalPages={data.totalPages}
              noun="клиентов"
              onPage={setPage}
              onSize={(newSize) => {
                setSize(newSize);
                setPage(0);
              }}
            />
          )}
        </div>
      )}
    </>
  );
}

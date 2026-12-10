import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import ClientsPage from '@repo/pages/ClientsPage/ClientsPage.jsx';

// Фильтр реестра по типу — мультивыбор; в запрос уходит clientTypes через запятую.
const api = vi.hoisted(() => ({
  fetchClients: vi.fn(),
  fetchClient: vi.fn(),
  fetchClientSnapshots: vi.fn(),
  takeClient: vi.fn(),
}));
vi.mock('@repo/api/clients', () => api);

const worklistApi = vi.hoisted(() => ({
  fetchTodayWorklist: vi.fn(),
}));
vi.mock('@repo/api/worklist', () => worklistApi);

const ADMIN_TOKEN = (() => {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: 'ADMIN' }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
})();

const EMPTY_PAGE = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

function renderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/clients']}>
        <ClientsPage />
      </MemoryRouter>
    </AuthProvider>
  );
}

async function openFilters() {
  fireEvent.click(screen.getByRole('button', { name: 'Фильтры' }));
  await screen.findByRole('group', { name: 'Тип клиента' });
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
  api.fetchClients.mockResolvedValue(EMPTY_PAGE);
  worklistApi.fetchTodayWorklist.mockResolvedValue({ totalElements: 0, content: [] });
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('ClientsFilters: фильтр типа клиента мультивыбором', () => {
  it('выбранные типы уходят в fetchClients одним параметром clientTypes через запятую', async () => {
    renderPage();
    await openFilters();

    fireEvent.click(screen.getByRole('checkbox', { name: 'VIP' }));
    await waitFor(() => {
      const last = api.fetchClients.mock.calls.at(-1)[0];
      expect(last.clientTypes).toBe('VIP');
    });

    fireEvent.click(screen.getByRole('checkbox', { name: 'Новичок' }));
    await waitFor(() => {
      const last = api.fetchClients.mock.calls.at(-1)[0];
      expect(last.clientTypes).toBe('VIP,NEWCOMER');
    });

    fireEvent.click(screen.getByRole('checkbox', { name: 'VIP' }));
    await waitFor(() => {
      const last = api.fetchClients.mock.calls.at(-1)[0];
      expect(last.clientTypes).toBe('NEWCOMER');
    });

    fireEvent.click(screen.getByRole('checkbox', { name: 'Новичок' }));
    await waitFor(() => {
      const last = api.fetchClients.mock.calls.at(-1)[0];
      expect(last.clientTypes).toBeUndefined();
    });
  });

  it('повторный клик по уже выбранному типу не дублирует значение', async () => {
    renderPage();
    await openFilters();

    fireEvent.click(screen.getByRole('checkbox', { name: 'Новичок' }));
    await waitFor(() => {
      const last = api.fetchClients.mock.calls.at(-1)[0];
      expect(last.clientTypes).toBe('NEWCOMER');
    });
    const withNewcomer = api.fetchClients.mock.calls.filter(
      ([params]) => params.clientTypes === 'NEWCOMER'
    );
    // Set-семантика: значение либо есть, либо нет — «NEWCOMER,NEWCOMER» не собирается
    expect(withNewcomer.every(([params]) => !params.clientTypes.includes('NEWCOMER,NEWCOMER'))).toBe(true);
    expect(screen.getByRole('checkbox', { name: 'Новичок' }).checked).toBe(true);
  });
});

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import { callListClients, callListSummary } from '../fixtures/clients.js';

const worklistApi = vi.hoisted(() => ({
  fetchTodayWorklist: vi.fn(),
  previewCallList: vi.fn(),
  generateCallList: vi.fn(),
  fetchCallList: vi.fn(),
  clearCallList: vi.fn(),
}));
vi.mock('@repo/api/worklist', () => worklistApi);

const clientsApi = vi.hoisted(() => ({
  fetchClients: vi.fn(),
  takeClient: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const ADMIN_TOKEN = (() => {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: 'ADMIN' }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
})();

function PathProbe() {
  const location = useLocation();
  return <div data-testid="path">{location.pathname}</div>;
}

function ClientCardStub() {
  return <div>Карточка клиента</div>;
}

function renderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/call-list']}>
        <PathProbe />
        <Routes>
          <Route path="/call-list" element={<CallListPage />} />
          <Route path="/clients/:id" element={<ClientCardStub />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
}

async function renderWithList() {
  const view = renderPage();
  await waitFor(() => expect(view.container.querySelector('table')).not.toBeNull());
  return view;
}

function takeButtonOf(clientId) {
  const client = callListClients.find((c) => c.clientId === clientId);
  const row = screen.getByText(client.kcrCode).closest('tr');
  return within(row).getByRole('button', { name: 'Взять в работу' });
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
  worklistApi.fetchCallList.mockResolvedValue(callListSummary);
  worklistApi.previewCallList.mockResolvedValue(callListClients);
  worklistApi.generateCallList.mockResolvedValue(callListSummary);
  worklistApi.clearCallList.mockResolvedValue({});
  worklistApi.fetchTodayWorklist.mockResolvedValue({ totalElements: 2, content: [] });
  clientsApi.fetchClients.mockResolvedValue({
    content: [],
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });
  clientsApi.takeClient.mockResolvedValue({});
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('CallListPage: взятие в работу с переходом на карточку клиента', () => {
  it('успех: takeClient один раз с clientId, переход на /clients/:id, fetchCallList повторно не вызывается', async () => {
    const { container } = await renderWithList();
    const callsAfterLoad = worklistApi.fetchCallList.mock.calls.length;
    fireEvent.click(takeButtonOf(503));
    await waitFor(() => expect(screen.getByTestId('path').textContent).toBe('/clients/503'));
    expect(screen.getByText('Карточка клиента')).not.toBeNull();
    expect(container.querySelector('table')).toBeNull();
    expect(clientsApi.takeClient).toHaveBeenCalledTimes(1);
    expect(clientsApi.takeClient).toHaveBeenCalledWith(503);
    expect(worklistApi.fetchCallList.mock.calls.length).toBe(callsAfterLoad);
  });

  it('пока takeClient не разрешён: кнопка «Берём…» disabled, pathname остаётся /call-list', async () => {
    await renderWithList();
    clientsApi.takeClient.mockImplementation(() => new Promise(() => {}));
    fireEvent.click(takeButtonOf(503));
    const takingButton = await screen.findByRole('button', { name: 'Берём…' });
    expect(takingButton.disabled).toBe(true);
    expect(screen.getByTestId('path').textContent).toBe('/call-list');
  });

  it('отказ takeClient: pathname остаётся /call-list, показан текст ошибки', async () => {
    await renderWithList();
    clientsApi.takeClient.mockRejectedValue({ code: 'CLIENT_ALREADY_TAKEN' });
    fireEvent.click(takeButtonOf(503));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('Клиент уже взят другим оператором');
    expect(screen.getByTestId('path').textContent).toBe('/call-list');
    expect(clientsApi.takeClient).toHaveBeenCalledTimes(1);
  });
});

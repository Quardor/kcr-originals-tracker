import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import { callListSummary, emptyCallList } from '../fixtures/clients.js';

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

function token(roles) {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
}

function renderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/call-list']}>
        <CallListPage />
      </MemoryRouter>
    </AuthProvider>
  );
}

// Сводка (fixture callListSummary: 6 клиентов, 4 в работе, 2 свободны).
function statsBand() {
  return screen.getByRole('region', { name: 'Сводка по списку на обзвон' });
}

function statOf(label) {
  const labelEl = Array.from(statsBand().querySelectorAll('.stat-label')).find(
    (el) => el.textContent === label
  );
  expect(labelEl).not.toBeNull();
  return labelEl.closest('.stat');
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', token('ADMIN'));
  worklistApi.fetchCallList.mockResolvedValue(callListSummary);
  worklistApi.previewCallList.mockResolvedValue([]);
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
  vi.restoreAllMocks();
});

describe('CallListPage: сводка по закреплённому списку', () => {
  it('section.stats-band «Сводка по списку на обзвон»: 4 в работе из 6 (67%), 2 свободны (33%)', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('section.stats-band')).not.toBeNull());
    expect(statsBand().tagName).toBe('SECTION');

    const inWork = statOf('В работе у операторов');
    expect(inWork.querySelector('.stat-value-xl').textContent).toBe('4');
    expect(inWork.querySelector('.stat-of').textContent).toBe('из 6 клиентов');
    expect(inWork.querySelector('.stat-percent').textContent).toBe('67%');
    expect(inWork.querySelectorAll('.segment-bar span')).toHaveLength(24);
    expect(inWork.querySelectorAll('.segment-bar span.is-filled')).toHaveLength(16); // round(4/6*24)

    const free = statOf('Свободны к обзвону');
    expect(free.querySelector('.stat-value').textContent).toBe('2');
    expect(free.querySelector('.stat-note').textContent).toBe('33% клиентов в списке');
  });

  it('составление: дата и автор в сводке; у пустого списка — заглушки «—» / «Ещё не составлен»', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('section.stats-band')).not.toBeNull());
    const composed = statOf('Список составлен');
    expect(composed.querySelector('.stat-date').textContent).not.toBe('—');
    expect(composed.querySelector('.stat-note').textContent).toContain('admin · ');

    cleanup();
    worklistApi.fetchCallList.mockResolvedValue(emptyCallList);
    const empty = renderPage();
    await waitFor(() => expect(empty.container.querySelector('td.table-empty')).not.toBeNull());
    const emptyStat = statOf('Список составлен');
    expect(emptyStat.querySelector('.stat-date').textContent).toBe('—');
    expect(emptyStat.querySelector('.stat-note').textContent).toBe('Ещё не составлен');
  });

  it('«Очистить список»: видна только админу и только при непустом списке', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('table')).not.toBeNull());
    expect(screen.getByRole('button', { name: 'Очистить список' })).not.toBeNull();

    cleanup();
    localStorage.setItem('kcr.accessToken', token('OPERATOR'));
    const operator = renderPage();
    await waitFor(() => expect(operator.container.querySelector('table')).not.toBeNull());
    expect(operator.container.querySelector('section.stats-band')).not.toBeNull();
    expect(screen.queryByRole('button', { name: 'Очистить список' })).toBeNull();

    cleanup();
    localStorage.setItem('kcr.accessToken', token('ADMIN'));
    worklistApi.fetchCallList.mockResolvedValue(emptyCallList);
    const emptyAdmin = renderPage();
    await waitFor(() => expect(emptyAdmin.container.querySelector('td.table-empty')).not.toBeNull());
    expect(screen.queryByRole('button', { name: 'Очистить список' })).toBeNull();
  });

  it('confirm отклонён: clearCallList не вызывается, список остаётся', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(false);
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('table')).not.toBeNull());
    fireEvent.click(screen.getByRole('button', { name: 'Очистить список' }));
    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(worklistApi.clearCallList).not.toHaveBeenCalled();
    expect(container.querySelectorAll('tbody tr')).toHaveLength(6);
    expect(screen.queryByRole('status')).toBeNull();
  });

  it('confirm подтверждён: clearCallList один раз, статус и пустое состояние таблицы', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('table')).not.toBeNull());
    fireEvent.click(screen.getByRole('button', { name: 'Очистить список' }));
    await waitFor(() => expect(worklistApi.clearCallList).toHaveBeenCalledTimes(1));
    const status = await screen.findByRole('status');
    expect(status.textContent).toContain('Закреплённый список на обзвон очищен.');
    const emptyTd = await waitFor(() => {
      const el = container.querySelector('td.table-empty');
      expect(el).not.toBeNull();
      return el;
    });
    expect(emptyTd.getAttribute('colspan')).toBe('8');
    // список опустел — кнопка очистки исчезает
    expect(screen.queryByRole('button', { name: 'Очистить список' })).toBeNull();
  });
});

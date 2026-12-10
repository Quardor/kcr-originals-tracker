import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import { callListClients, callListSummary } from '../fixtures/clients.js';
import { prioritizeCriteria } from '../tests-local/callListFixtures.js';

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
  fetchClientIdsByKcrCodes: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const aiApi = vi.hoisted(() => ({
  prioritize: vi.fn(),
  exportXlsx: vi.fn(),
}));
vi.mock('@repo/api/ai', () => aiApi);

function token(roles) {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
}

function renderAt(initialEntries) {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={initialEntries}>
        <Routes>
          <Route path="/call-list" element={<CallListPage />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', token('ADMIN'));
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
  clientsApi.fetchClientIdsByKcrCodes.mockResolvedValue([]);
  aiApi.prioritize.mockResolvedValue({ criteria: prioritizeCriteria });
  aiApi.exportXlsx.mockResolvedValue(undefined);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('CallListPage: вкладки режима подбора', () => {
  it('админ: tablist «Режим подбора» ровно с двумя вкладками «Закреплённый список · 6» и «Составить список»', async () => {
    renderAt(['/call-list']);
    await screen.findByRole('tab', { name: 'Закреплённый список · 6' });
    const tablist = screen.getByRole('tablist');
    expect(tablist.getAttribute('aria-label')).toBe('Режим подбора');
    const tabs = screen.getAllByRole('tab');
    expect(tabs).toHaveLength(2);
    expect(tabs[0].textContent).toBe('Закреплённый список · 6');
    expect(tabs[1].textContent).toBe('Составить список');
    expect(tabs[0].getAttribute('aria-selected')).toBe('true');
    expect(tabs[1].getAttribute('aria-selected')).toBe('false');
  });

  it('начальная вкладка «Закреплённый список» без location.state; списка режимов составления нет', async () => {
    renderAt(['/call-list']);
    await waitFor(() => expect(screen.getByRole('table')).not.toBeNull());
    expect(screen.getByRole('tab', { name: /Закреплённый список/ }).getAttribute('aria-selected')).toBe('true');
    expect(screen.queryByRole('radiogroup', { name: 'Способ отбора клиентов' })).toBeNull();
    expect(screen.queryByRole('radio', { name: 'По фильтрам' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Предпросмотр списка' })).toBeNull();
    expect(screen.queryByPlaceholderText(/^Например:/)).toBeNull();
  });

  it('location.state { tab: compose } у админа: сразу активна «Составить список», по умолчанию режим «По фильтрам»', async () => {
    const { container } = renderAt([{ pathname: '/call-list', state: { tab: 'compose' } }]);
    const radiogroup = await screen.findByRole('radiogroup', { name: 'Способ отбора клиентов' });
    const radios = screen.getAllByRole('radio');
    expect(radios).toHaveLength(2);
    expect(radios[0].textContent).toBe('По фильтрам');
    expect(radios[1].textContent).toBe('По описанию');
    expect(radios[0].getAttribute('aria-checked')).toBe('true');
    expect(radios[0].classList.contains('is-active')).toBe(true);
    expect(radios[1].getAttribute('aria-checked')).toBe('false');
    expect(radios[1].classList.contains('is-active')).toBe(false);

    // закреплённый список скрыт (вкладка не та): ни сводки, ни «Действие» в таблице;
    // видна карточка предпросмотра режима «По фильтрам»
    expect(screen.queryByRole('region', { name: 'Сводка по списку на обзвон' })).toBeNull();
    expect(screen.queryByRole('columnheader', { name: 'Действие' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Взять в работу' })).toBeNull();
    expect(screen.getByText('Настройте критерии отбора и нажмите «Предпросмотр списка».')).not.toBeNull();
    expect(screen.getByRole('button', { name: 'Предпросмотр списка' })).not.toBeNull();
    expect(worklistApi.fetchCallList).toHaveBeenCalledTimes(1);

    // неактивный режим «По описанию» остаётся смонтированным внутри div[hidden]
    const hiddenWrap = container.querySelector('div[hidden]');
    expect(hiddenWrap).not.toBeNull();
    expect(hiddenWrap.querySelector('textarea[placeholder^="Например:"]')).not.toBeNull();
    expect(radiogroup.getAttribute('aria-label')).toBe('Способ отбора клиентов');
  });

  it('location.state { tab: compose, mode: prompt }: начальный режим «По описанию», «По фильтрам» спрятан в div[hidden]', async () => {
    const { container } = renderAt([
      { pathname: '/call-list', state: { tab: 'compose', mode: 'prompt' } },
    ]);
    await screen.findByRole('button', { name: 'Подобрать' });
    const promptRadio = screen.getByRole('radio', { name: 'По описанию' });
    expect(promptRadio.getAttribute('aria-checked')).toBe('true');
    expect(promptRadio.classList.contains('is-active')).toBe(true);
    const filtersRadio = screen.getByRole('radio', { name: 'По фильтрам' });
    expect(filtersRadio.getAttribute('aria-checked')).toBe('false');
    expect(filtersRadio.classList.contains('is-active')).toBe(false);

    // форма фильтров спрятана целиком в div[hidden], панель описания видима
    expect(screen.queryByRole('button', { name: 'Предпросмотр списка' })).toBeNull();
    const hiddenWraps = container.querySelectorAll('div[hidden]');
    expect(hiddenWraps).toHaveLength(1);
    expect(hiddenWraps[0].querySelector('form.filters')).not.toBeNull();
    expect(container.querySelector('textarea[placeholder^="Например:"]').closest('div[hidden]')).toBeNull();
  });

  it('оператор: tablist нет, вкладок нет, показан только закреплённый список', async () => {
    localStorage.setItem('kcr.accessToken', token('OPERATOR'));
    renderAt([{ pathname: '/call-list', state: { tab: 'compose', mode: 'prompt' } }]);
    await waitFor(() => expect(screen.getByRole('table')).not.toBeNull());
    expect(screen.queryByRole('tablist')).toBeNull();
    expect(screen.queryAllByRole('tab')).toHaveLength(0);
    expect(screen.queryByRole('radiogroup', { name: 'Способ отбора клиентов' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Предпросмотр списка' })).toBeNull();
    expect(screen.queryByPlaceholderText(/^Например:/)).toBeNull();
  });
});

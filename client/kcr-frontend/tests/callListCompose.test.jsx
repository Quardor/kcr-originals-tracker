import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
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
  fetchClientIdsByKcrCodes: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const ADMIN_TOKEN = (() => {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: 'ADMIN' }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
})();

const DEFAULT_REQUEST = {
  hasDebt: true,
  minDebt: 1,
  minUntransferredPercent: 5,
  maxUntransferredPercent: null,
  lowDynamics: true,
  dynamicsCategory: null,
  clientTypes: null,
  search: null,
};

const EMPTY_HINT = 'Настройте критерии отбора и нажмите «Предпросмотр списка».';

function renderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/call-list']}>
        <CallListPage />
      </MemoryRouter>
    </AuthProvider>
  );
}

async function openCompose(view) {
  await waitFor(() => expect(view.container.querySelector('table')).not.toBeNull());
  fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
  await screen.findByRole('button', { name: 'Предпросмотр списка' });
}

function searchBox() {
  return screen.getByRole('searchbox', { name: 'Поиск по названию, коду KCR или ИНН' });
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
  clientsApi.fetchClientIdsByKcrCodes.mockResolvedValue([]);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('CallListPage: форма «Составить список»', () => {
  it('form.filters: поиск type=search, «Фильтры» aria-expanded=true, бейдж активных критериев, панель открыта по умолчанию', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    expect(container.querySelector('form.filters')).not.toBeNull();
    expect(searchBox().getAttribute('type')).toBe('search');

    const toggle = screen.getByRole('button', { name: /^Фильтры/ });
    expect(toggle.getAttribute('aria-expanded')).toBe('true');
    // активные критерии по умолчанию: hasDebt, minDebt=1, minUntransferredPercent=5, lowDynamics
    expect(toggle.querySelector('.filters-count').textContent).toBe('4');

    // панель открыта: все поля на месте; тип клиента — мультивыбор чекбоксами
    expect(screen.getByRole('group', { name: 'Тип клиента' })).not.toBeNull();
    expect(screen.getByRole('checkbox', { name: 'VIP' })).not.toBeNull();
    expect(screen.getByRole('checkbox', { name: 'Новичок' }).checked).toBe(false);
    expect(screen.getByRole('combobox', { name: 'Категория динамики' })).not.toBeNull();
    // подпись чекбокса низкой динамики после реворка панели — «Только низкая»
    expect(screen.getByRole('checkbox', { name: 'Только низкая' }).checked).toBe(true);
    expect(screen.getByRole('checkbox', { name: 'Только с долгом' }).checked).toBe(true);
    expect(screen.getByRole('spinbutton', { name: 'Мин. долг (документов)' }).value).toBe('1');
    // доступное имя поля включает и подсказку порога ТЗ внутри label — сравниваем по началу
    expect(screen.getByRole('spinbutton', { name: /^Мин\. % непереданных/ }).value).toBe('5');
    expect(screen.getByRole('spinbutton', { name: 'Макс. % непереданных' }).value).toBe('');

    // сворачивание панели прячет поля
    fireEvent.click(screen.getByRole('button', { name: /^Фильтры/ }));
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(screen.queryByRole('group', { name: 'Тип клиента' })).toBeNull();
  });

  it('без предпросмотра карточка показывает подсказку; submit по умолчанию → previewCallList(DEFAULT_REQUEST)', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    expect(screen.getByText(EMPTY_HINT)).not.toBeNull();
    // карточка есть всегда, но без предпросмотра заголовок — просто «Предпросмотр»
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');

    fireEvent.click(screen.getByRole('button', { name: 'Предпросмотр списка' }));
    await screen.findByText('Предпросмотр · 6');
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);
    expect(worklistApi.previewCallList).toHaveBeenCalledWith(DEFAULT_REQUEST);
  });

  it('результат предпросмотра: .table-card «Предпросмотр · 6», 7 колонок без «Действие»', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    fireEvent.click(screen.getByRole('button', { name: 'Предпросмотр списка' }));
    await screen.findByText('Предпросмотр · 6');
    const head = container.querySelector('.table-card-head');
    expect(head.querySelector('h2').textContent).toBe('Предпросмотр · 6');
    const ths = container.querySelectorAll('.table-card thead th');
    expect(ths).toHaveLength(7);
    expect(Array.from(ths).map((th) => th.textContent.trim())).toEqual([
      'Клиент / ИНН',
      'Всего док.',
      'Не передано',
      '% непереданных',
      'Динамика',
      'Этап работы',
      'Ответственный',
    ]);
    expect(container.querySelectorAll('.table-card tbody tr')).toHaveLength(6);
  });

  it('смена фильтра сбрасывает предпросмотр; бейдж «Фильтров» считает выбранные clientTypes', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    fireEvent.click(screen.getByRole('button', { name: 'Предпросмотр списка' }));
    await screen.findByText('Предпросмотр · 6');

    fireEvent.change(searchBox(), { target: { value: 'ТСТ' } });
    await screen.findByText(EMPTY_HINT);
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');
    expect(screen.queryByText(/^Предпросмотр · /)).toBeNull();
    // поиск не входит в бейдж — считаются только критерии панели
    expect(screen.getByRole('button', { name: /^Фильтры/ }).querySelector('.filters-count').textContent).toBe('4');

    fireEvent.click(screen.getByRole('checkbox', { name: 'VIP' }));
    await screen.findByText(EMPTY_HINT);
    expect(screen.getByRole('button', { name: /^Фильтры/ }).querySelector('.filters-count').textContent).toBe('5');
  });

  it('ответ предпросмотра, прилетевший после смены фильтра, игнорируется', async () => {
    const { container } = renderPage();
    await openCompose({ container });

    let resolveStale;
    worklistApi.previewCallList.mockImplementationOnce(
      () => new Promise((resolve) => { resolveStale = resolve; })
    );
    fireEvent.click(screen.getByRole('button', { name: 'Предпросмотр списка' }));
    await screen.findByText('Формирование предпросмотра списка…');

    // смена фильтра обесценивает летящий запрос
    fireEvent.change(searchBox(), { target: { value: 'ТСТ' } });
    await screen.findByText(EMPTY_HINT);

    resolveStale(callListClients);
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 25));
    });
    expect(screen.queryByText(/^Предпросмотр · /)).toBeNull();
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');
    expect(screen.getByText(EMPTY_HINT)).not.toBeNull();
  });

  it('повторный submit, пока предпросмотр грузится, игнорируется (один запрос)', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    worklistApi.previewCallList.mockImplementationOnce(() => new Promise(() => {}));
    const submit = await screen.findByRole('button', { name: 'Предпросмотр списка' });
    fireEvent.click(submit);
    await screen.findByText('Формирование предпросмотра списка…');
    // кнопка теперь «Загрузка предпросмотра…» и disabled — второй запрос не уходит
    fireEvent.click(submit);
    expect(submit.disabled).toBe(true);
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);
  });
});

describe('CallListPage: закрепление составленного списка', () => {
  it('«Составить список (N клиентов)» → generateCallList с тем же запросом, вкладка списка, статус', async () => {
    const { container } = renderPage();
    await openCompose({ container });
    fireEvent.click(screen.getByRole('button', { name: 'Предпросмотр списка' }));
    await screen.findByText('Предпросмотр · 6');
    const previewRequest = worklistApi.previewCallList.mock.calls[0][0];

    fireEvent.click(screen.getByRole('button', { name: 'Составить список (6 клиентов)' }));
    await screen.findByRole('status');
    expect(worklistApi.generateCallList).toHaveBeenCalledTimes(1);
    expect(worklistApi.generateCallList.mock.calls[0][0]).toEqual(previewRequest);
    expect(worklistApi.generateCallList.mock.calls[0][0]).toEqual(DEFAULT_REQUEST);

    // вкладка «Закреплённый список» снова активна, панели составления нет
    expect(screen.getByRole('tab', { name: /Закреплённый список/ }).getAttribute('aria-selected')).toBe('true');
    expect(screen.queryByRole('button', { name: 'Предпросмотр списка' })).toBeNull();
    expect(container.querySelector('tbody tr')).not.toBeNull();
    const status = screen.getByRole('status');
    expect(status.textContent).toContain('Список на обзвон успешно составлен и закреплён');
    expect(status.textContent).toContain('Клиентов в списке: 6');
  });
});

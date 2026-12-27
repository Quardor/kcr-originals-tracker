import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import {
  callList45,
  callList45Generated,
  callList45InWorkCount,
  callList45Page,
  emptyCallListPage,
} from '../tests-local/callListFixtures.js';

// Серверная пагинация закреплённого списка: GET /worklist/call-list?page&size возвращает
// срез страницы (clients), totalElements/totalPages по всему списку; страница и размер
// сбрасываются при закреплении нового списка и при очистке.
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

function renderPage() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/call-list']}>
        <CallListPage />
      </MemoryRouter>
    </AuthProvider>
  );
}

// Код клиента из первой ячейки строки: span.cell-code «GEN00600 · ИНН».
function rowCodes(container) {
  return Array.from(container.querySelectorAll('tbody tr')).map(
    (tr) => tr.querySelector('span.cell-code').textContent.split(' · ')[0]
  );
}

function callListCalls() {
  return worklistApi.fetchCallList.mock.calls.map((call) => call[0]);
}

// Плитка сводки по подписи; занятость в сводке — число «в работе» по всему списку.
function statOf(label) {
  const band = screen.getByRole('region', { name: 'Сводка по списку на обзвон' });
  const labelEl = Array.from(band.querySelectorAll('.stat-label')).find(
    (el) => el.textContent === label
  );
  expect(labelEl).not.toBeNull();
  return labelEl.closest('.stat');
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
  worklistApi.fetchCallList.mockImplementation(({ page = 0, size = 20 } = {}) =>
    Promise.resolve(callList45Page(page, size))
  );
  worklistApi.previewCallList.mockResolvedValue(callList45.slice(0, 5));
  worklistApi.generateCallList.mockResolvedValue(callList45Generated);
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

describe('CallListPage: серверная пагинация закреплённого списка', () => {
  it('монтируется с page=0&size=20 и рендерит срез первой страницы, «1–20 из 45 клиентов»', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));

    expect(worklistApi.fetchCallList).toHaveBeenCalledWith({ page: 0, size: 20 });
    expect(rowCodes(container)).toEqual(callList45.slice(0, 20).map((c) => c.kcrCode));
    expect(screen.getByText('1–20 из 45 клиентов')).not.toBeNull();
    // Сводка берёт «в работе» из inWorkCount по всему списку (30), а не из среза страницы (13)
    expect(statOf('В работе у операторов').querySelector('.stat-value-xl').textContent).toBe(
      String(callList45InWorkCount)
    );
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1');
    const sizeSelect = screen.getByRole('combobox', { name: 'Строк:' });
    expect(sizeSelect.value).toBe('20');
    expect(Array.from(sizeSelect.options).map((o) => o.value)).toEqual(['20', '50', '100']);
  });

  it('клик по странице 2 перечитывает список с page=1 и рендерит срез 21–40', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));

    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(screen.getByText('21–40 из 45 клиентов')).not.toBeNull());

    expect(worklistApi.fetchCallList).toHaveBeenLastCalledWith({ page: 1, size: 20 });
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));
    expect(rowCodes(container)).toEqual(callList45.slice(20, 40).map((c) => c.kcrCode));
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('2');
    // На другой странице сводка показывает тот же счётчик по всему списку
    expect(statOf('В работе у операторов').querySelector('.stat-value-xl').textContent).toBe(
      String(callList45InWorkCount)
    );
    expect(statOf('Свободны к обзвону').querySelector('.stat-value').textContent).toBe(
      String(callList45.length - callList45InWorkCount)
    );
  });

  it('размер 50: перечитывание с page=0&size=50 и все 45 строк одной страницей', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));

    fireEvent.change(screen.getByRole('combobox', { name: 'Строк:' }), { target: { value: '50' } });
    await waitFor(() => expect(screen.getByText('1–45 из 45 клиентов')).not.toBeNull());

    expect(worklistApi.fetchCallList).toHaveBeenLastCalledWith({ page: 0, size: 50 });
    expect(container.querySelectorAll('tbody tr')).toHaveLength(45);
    expect(rowCodes(container)).toEqual(callList45.map((c) => c.kcrCode));
    expect(container.querySelector('.pagination-pages')).toBeNull();
  });

  it('закрепление нового списка со страницы 2: сброс на страницу 0 и перечитывание', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(screen.getByText('21–40 из 45 клиентов')).not.toBeNull());

    // Составляем и закрепляем новый список по фильтрам
    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Предпросмотр списка' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Составить список (5 клиентов)' }));
    await screen.findByRole('status');

    // Пагинация сброшена: список перечитан с page=0
    await waitFor(() => expect(callListCalls()).toEqual([{ page: 0, size: 20 }, { page: 1, size: 20 }, { page: 0, size: 20 }]));
    fireEvent.click(screen.getByRole('tab', { name: 'Закреплённый список · 45' }));
    await waitFor(() => expect(screen.getByText('1–20 из 45 клиентов')).not.toBeNull());
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1');
    expect(rowCodes(container)).toEqual(callList45.slice(0, 20).map((c) => c.kcrCode));
    // Размер страницы остаётся выбранным: ответ generate (size = 45) в селектор не попадает
    expect(screen.getByRole('combobox', { name: 'Строк:' }).value).toBe('20');
    expect(statOf('В работе у операторов').querySelector('.stat-value-xl').textContent).toBe(
      String(callList45InWorkCount)
    );
  });

  it('закрепление с первой страницы: ответ generate (size = 45) не попадает в пагинацию — принудительное перечитывание с выбранным размером', async () => {
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));

    // Закрепляем список, не трогая страницу: смена страницы не вызвала бы перечитывание
    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Предпросмотр списка' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Составить список (5 клиентов)' }));
    await screen.findByRole('status');

    // Список перечитан выбранным размером, хотя страница не менялась
    await waitFor(
      () => expect(callListCalls()).toEqual([{ page: 0, size: 20 }, { page: 0, size: 20 }])
    );
    await waitFor(() => expect(screen.getByText('1–20 из 45 клиентов')).not.toBeNull());
    expect(screen.getByRole('combobox', { name: 'Строк:' }).value).toBe('20');
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1');
    expect(container.querySelectorAll('tbody tr')).toHaveLength(20);
  });

  it('очистка списка со страницы 2: сброс на страницу 0, пустая таблица', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true);
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelectorAll('tbody tr')).toHaveLength(20));
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(screen.getByText('21–40 из 45 клиентов')).not.toBeNull());

    worklistApi.fetchCallList.mockImplementation(() => Promise.resolve(emptyCallListPage));
    fireEvent.click(screen.getByRole('button', { name: 'Очистить список' }));
    await waitFor(() => expect(worklistApi.clearCallList).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(callListCalls()).toEqual([{ page: 0, size: 20 }, { page: 1, size: 20 }, { page: 0, size: 20 }]));
    await waitFor(() => expect(container.querySelector('td.table-empty')).not.toBeNull());
    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(container.querySelector('.pagination-info').textContent).toBe('Ничего не найдено');
  });
});

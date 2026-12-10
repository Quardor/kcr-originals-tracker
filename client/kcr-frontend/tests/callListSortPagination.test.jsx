import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import { callListClients, callListSummary } from '../fixtures/clients.js';
import { callList45Summary } from '../tests-local/callListFixtures.js';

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

async function renderWithList(summary = callListSummary) {
  worklistApi.fetchCallList.mockResolvedValue(summary);
  const view = renderPage();
  await waitFor(() => expect(view.container.querySelector('tbody tr')).not.toBeNull());
  return view;
}

function thOf(title) {
  return screen.getByText(title).closest('th');
}

// Код клиента из первой ячейки строки: span.cell-code «TST00498 · ИНН».
function rowCodes(container) {
  return Array.from(container.querySelectorAll('tbody tr')).map(
    (tr) => tr.querySelector('span.cell-code').textContent.split(' · ')[0]
  );
}

function columnValues(container, index) {
  return Array.from(container.querySelectorAll('tbody tr')).map(
    (tr) => tr.querySelectorAll('td')[index].textContent.trim()
  );
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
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
});

describe('CallListPage: сортировка закреплённого списка', () => {
  it('1-й клик по «Всего док.» — по возрастанию, 2-й — по убыванию, далее цикл; до кликов — серверный порядок', async () => {
    const { container } = await renderWithList();
    const serverOrder = rowCodes(container);
    expect(serverOrder).toEqual(['TST00498', 'TST00499', 'TST00500', 'TST00501', 'TST00502', 'TST00503']);

    fireEvent.click(thOf('Всего док.'));
    expect(thOf('Всего док.').getAttribute('aria-sort')).toBe('ascending');
    expect(thOf('Всего док.').querySelector('.sort-arrow').textContent).toBe(' ↑');
    expect(columnValues(container, 1)).toEqual(['9', '15', '27', '42', '63', '118']);

    fireEvent.click(thOf('Всего док.'));
    expect(thOf('Всего док.').getAttribute('aria-sort')).toBe('descending');
    expect(thOf('Всего док.').querySelector('.sort-arrow').textContent).toBe(' ↓');
    expect(columnValues(container, 1)).toEqual(['118', '63', '42', '27', '15', '9']);

    // третий клик продолжает цикл asc → desc → asc («пустой sortBy» — исходное состояние до кликов)
    fireEvent.click(thOf('Всего док.'));
    expect(thOf('Всего док.').getAttribute('aria-sort')).toBe('ascending');
    expect(thOf('Всего док.').querySelector('.sort-arrow').textContent).toBe(' ↑');
    expect(columnValues(container, 1)).toEqual(['9', '15', '27', '42', '63', '118']);
  });

  it('клик по другой колонке начинает её сортировку с возрастания («% непереданных»)', async () => {
    const { container } = await renderWithList();
    fireEvent.click(thOf('Всего док.'));
    fireEvent.click(thOf('% непереданных'));
    expect(thOf('Всего док.').getAttribute('aria-sort')).toBe('none');
    expect(thOf('% непереданных').getAttribute('aria-sort')).toBe('ascending');
    expect(columnValues(container, 3)).toEqual(['14.3%', '16.7%', '18.5%', '26.7%', '28.8%', '33.3%']);
  });

  it('все 7 колонок — th.th-sortable, только «Действие» не сортируется', async () => {
    const { container } = await renderWithList();
    const ths = container.querySelectorAll('thead th');
    expect(ths).toHaveLength(8);
    const sortable = Array.from(ths).filter((th) => th.classList.contains('th-sortable'));
    expect(sortable).toHaveLength(7);
    expect(ths[7].textContent.trim()).toBe('Действие');
    expect(ths[7].classList.contains('th-sortable')).toBe(false);
  });
});

describe('CallListPage: клиентская пагинация (45 клиентов)', () => {
  it('по умолчанию 20 строк: «1–20 из 45 клиентов», кнопки страниц 1–3, селект «Строк:» 20/50/100', async () => {
    const { container } = await renderWithList(callList45Summary);
    expect(container.querySelectorAll('tbody tr')).toHaveLength(20);
    expect(screen.getByText('1–20 из 45 клиентов')).not.toBeNull();
    const pageButtons = Array.from(container.querySelectorAll('.pagination-page')).filter(
      (b) => !b.classList.contains('pagination-next')
    );
    expect(pageButtons.map((b) => b.textContent)).toEqual(['1', '2', '3']);
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1');
    const sizeSelect = screen.getByRole('combobox', { name: 'Строк:' });
    expect(sizeSelect.value).toBe('20');
    expect(Array.from(sizeSelect.options).map((o) => o.value)).toEqual(['20', '50', '100']);
  });

  it('страница 2 = строки 21–40, последняя = 41–45 (5 строк)', async () => {
    const { container } = await renderWithList(callList45Summary);
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(screen.getByText('21–40 из 45 клиентов')).not.toBeNull());
    expect(container.querySelectorAll('tbody tr')).toHaveLength(20);
    expect(container.querySelector('span.cell-code').textContent).toMatch(/^GEN00620 ·/);

    fireEvent.click(screen.getByRole('button', { name: '3' }));
    await waitFor(() => expect(screen.getByText('41–45 из 45 клиентов')).not.toBeNull());
    expect(container.querySelectorAll('tbody tr')).toHaveLength(5);
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('3');
    expect(container.querySelector('.pagination-next').disabled).toBe(true);
  });

  it('размер 50 → одна страница со всеми 45 строками, кнопки страниц исчезают', async () => {
    const { container } = await renderWithList(callList45Summary);
    fireEvent.change(screen.getByRole('combobox', { name: 'Строк:' }), { target: { value: '50' } });
    await waitFor(() => expect(screen.getByText('1–45 из 45 клиентов')).not.toBeNull());
    expect(container.querySelectorAll('tbody tr')).toHaveLength(45);
    expect(container.querySelector('.pagination-pages')).toBeNull();
  });

  it('смена сортировки возвращает на первую страницу', async () => {
    const { container } = await renderWithList(callList45Summary);
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(screen.getByText('21–40 из 45 клиентов')).not.toBeNull());
    fireEvent.click(thOf('Всего док.'));
    await waitFor(() => expect(screen.getByText('1–20 из 45 клиентов')).not.toBeNull());
    expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1');
  });
});

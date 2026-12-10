import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import { callListClients, callListSummary, emptyCallList } from '../fixtures/clients.js';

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

function expectHead(table, thCount) {
  const ths = table.querySelectorAll('thead th');
  expect(ths).toHaveLength(thCount);
  expect(ths[0].textContent.trim()).toBe('Клиент / ИНН');
  const texts = Array.from(ths).map((th) => th.textContent.trim());
  expect(texts).not.toContain('Код KCR');
  expect(texts).not.toContain('Организация');
  expect(texts).not.toContain('ИНН');
}

function expectClientRow(tr, client, tdCount) {
  const tds = tr.querySelectorAll('td');
  expect(tds).toHaveLength(tdCount);
  const first = tds[0];
  expect(first.classList.contains('cell-wide')).toBe(true);
  const stack = first.querySelector(':scope > div.cell-stack');
  expect(stack).not.toBeNull();
  expect(stack.children).toHaveLength(2);
  const link = stack.querySelector(':scope > a.client-name');
  expect(link).not.toBeNull();
  expect(link.getAttribute('href')).toBe(`/clients/${client.clientId}`);
  expect(link.textContent).toBe(client.organizationName ?? client.kcrCode);
  const code = stack.querySelector(':scope > span.cell-code');
  expect(code).not.toBeNull();
  expect(code.textContent).toBe(`${client.kcrCode} · ${client.inn}`);
  expect(tr.querySelector('a.cell-link')).toBeNull();
  const innCells = Array.from(tds).filter((td) => td.textContent.trim() === client.inn);
  expect(innCells).toHaveLength(0);
}

function expectNullNameRow(rows) {
  const nullClient = callListClients.find((client) => client.organizationName === null);
  const row = Array.from(rows).find((tr) =>
    tr.querySelector('span.cell-code')?.textContent.startsWith(nullClient.kcrCode)
  );
  expect(row).not.toBeUndefined();
  expect(row.querySelector('a.client-name').textContent).toBe(nullClient.kcrCode);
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

describe('CallListPage: закреплённый список (вкладка «Закреплённый список»)', () => {
  it('thead: ровно 8 th, первый — «Клиент / ИНН», старых заголовков нет', async () => {
    const { container } = renderPage();
    const table = await waitFor(() => {
      const el = container.querySelector('table');
      expect(el).not.toBeNull();
      return el;
    });
    expectHead(table, 8);
  });

  it('первая ячейка каждой строки: td.cell-wide > div.cell-stack > a.client-name + span.cell-code', async () => {
    const { container } = renderPage();
    const table = await waitFor(() => {
      const el = container.querySelector('table');
      expect(el).not.toBeNull();
      return el;
    });
    const rows = table.querySelectorAll('tbody tr');
    expect(rows).toHaveLength(callListClients.length);
    callListClients.forEach((client, i) => expectClientRow(rows[i], client, 8));
    expect(container.querySelectorAll('a.cell-link')).toHaveLength(0);
  });

  it('при organizationName === null текст ссылки = kcrCode', async () => {
    const { container } = renderPage();
    const table = await waitFor(() => {
      const el = container.querySelector('table');
      expect(el).not.toBeNull();
      return el;
    });
    expectNullNameRow(table.querySelectorAll('tbody tr'));
  });
});

describe('CallListPage: предпросмотр админа (вкладка «Составить список»)', () => {
  // После редизайна предпросмотр — обычная карточка .table-card с заголовком «Предпросмотр · N»
  // (обёртки .call-list-preview больше нет); ждём заголовок — значит, ответ предпросмотра пришёл.
  async function openPreview(container) {
    await waitFor(() => expect(container.querySelector('table')).not.toBeNull());
    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Предпросмотр списка' }));
    return waitFor(() => {
      const head = container.querySelector('.table-card-head h2');
      expect(head?.textContent).toBe(`Предпросмотр · ${callListClients.length}`);
      const el = container.querySelector('.table-card table');
      expect(el).not.toBeNull();
      return el;
    });
  }

  it('thead: ровно 7 th, первый — «Клиент / ИНН», старых заголовков нет', async () => {
    const { container } = renderPage();
    const table = await openPreview(container);
    expectHead(table, 7);
  });

  it('первая ячейка каждой строки: td.cell-wide > div.cell-stack > a.client-name + span.cell-code', async () => {
    const { container } = renderPage();
    const table = await openPreview(container);
    const rows = table.querySelectorAll('tbody tr');
    expect(rows).toHaveLength(callListClients.length);
    callListClients.forEach((client, i) => expectClientRow(rows[i], client, 7));
    expect(container.querySelectorAll('a.cell-link')).toHaveLength(0);
  });

  it('при organizationName === null текст ссылки = kcrCode', async () => {
    const { container } = renderPage();
    const table = await openPreview(container);
    expectNullNameRow(table.querySelectorAll('tbody tr'));
  });
});

describe('CallListPage: пустые состояния', () => {
  it('пустой закреплённый список: td[colspan] = 8 = числу th', async () => {
    worklistApi.fetchCallList.mockResolvedValue(emptyCallList);
    const { container } = renderPage();
    const emptyTd = await waitFor(() => {
      const el = container.querySelector('td.table-empty');
      expect(el).not.toBeNull();
      return el;
    });
    expect(container.querySelectorAll('thead th')).toHaveLength(8);
    expect(emptyTd.getAttribute('colspan')).toBe('8');
  });

  it('пустой предпросмотр: td[colspan] = 7 = числу th', async () => {
    worklistApi.fetchCallList.mockResolvedValue(emptyCallList);
    worklistApi.previewCallList.mockResolvedValue([]);
    const { container } = renderPage();
    await waitFor(() => expect(container.querySelector('td.table-empty')).not.toBeNull());
    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Предпросмотр списка' }));
    // ждём заголовок «Предпросмотр · 0» — ответ предпросмотра (пустой) обработан
    await screen.findByText('Предпросмотр · 0');
    const emptyTd = await waitFor(() => {
      const el = container.querySelector('.table-card td.table-empty');
      expect(el).not.toBeNull();
      return el;
    });
    expect(container.querySelectorAll('.table-card thead th')).toHaveLength(7);
    expect(emptyTd.getAttribute('colspan')).toBe('7');
  });
});

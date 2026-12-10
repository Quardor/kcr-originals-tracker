import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import ClientFormPage from '@repo/pages/ClientFormPage/ClientFormPage.jsx';

// Контракт мульти-типов: форма шлёт clientTypes массивом; workStartDate уходит
// только у админа (оператору поле disabled, в теле запроса его нет).
const api = vi.hoisted(() => ({
  fetchClient: vi.fn(),
  createClient: vi.fn(),
  updateClient: vi.fn(),
}));
vi.mock('@repo/api/clients', () => api);

function tokenFor(role) {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: role }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
}

const CLIENT = {
  id: 5,
  kcrCode: 'ABC00005',
  inn: '7707083893',
  organizationName: 'ООО Ромашка',
  internalId: null,
  clientTypes: ['VIP', 'NEWCOMER'],
  isNewcomer: true,
  workStartDate: '2026-06-15',
  kcrActive: true,
  kcrBlocked: false,
  tariff: null,
  ekbTravelTime: null,
  manager: null,
  flags: [],
  contactPerson: null,
  contactPhone: null,
  contactEmail: null,
};

function renderForm(path) {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/clients/new" element={<ClientFormPage />} />
          <Route path="/clients/:id/edit" element={<ClientFormPage />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
}

beforeEach(() => {
  api.fetchClient.mockResolvedValue(CLIENT);
  api.createClient.mockResolvedValue({ id: 99 });
  api.updateClient.mockResolvedValue({ id: 5 });
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('ClientFormPage: мультивыбор типов клиента', () => {
  it('редактирование: чекбоксы отражают clientTypes, автоматический «Новичок» — подсказкой', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: 'VIP' }).checked).toBe(true));
    expect(screen.getByRole('checkbox', { name: 'Новичок' }).checked).toBe(true);
    expect(screen.getByRole('checkbox', { name: 'Технологический партнёр' }).checked).toBe(false);
    expect(screen.getByText(/«Новичок» также проставляется автоматически/)).not.toBeNull();
    expect(screen.getByLabelText(/Дата начала работы/).value).toBe('2026-06-15');
  });

  it('снятие и установка типов уходит в PATCH одним массивом clientTypes', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: 'VIP' }).checked).toBe(true));

    fireEvent.click(screen.getByRole('checkbox', { name: 'VIP' })); // ['NEWCOMER']
    fireEvent.click(screen.getByRole('checkbox', { name: 'Работает через маркетплейс' })); // + WORKS_VIA_MP
    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateClient).toHaveBeenCalledTimes(1));

    const [, body] = api.updateClient.mock.calls[0];
    expect(Array.isArray(body.clientTypes)).toBe(true);
    expect([...body.clientTypes].sort()).toEqual(['NEWCOMER', 'WORKS_VIA_MP']);
  });

  it('неизменённый набор типов в PATCH не уходит', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: 'VIP' }).checked).toBe(true));

    fireEvent.click(screen.getByRole('checkbox', { name: 'Работает через маркетплейс' }));
    fireEvent.click(screen.getByRole('checkbox', { name: 'Работает через маркетплейс' })); // вернули как было
    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateClient).toHaveBeenCalledTimes(1));
    expect(api.updateClient.mock.calls[0][1].clientTypes).toBeUndefined();
  });

  it('админ: дата начала работы редактируема (type=date, не disabled)', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/5/edit');
    const dateInput = await screen.findByLabelText(/Дата начала работы/);
    expect(dateInput.getAttribute('type')).toBe('date');
    expect(dateInput.disabled).toBe(false);
    expect(dateInput.value).toBe('2026-06-15');
  });

  it('админ: неизменённая дата в PATCH не уходит, изменённая уходит как YYYY-MM-DD', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByLabelText(/Дата начала работы/).value).toBe('2026-06-15'));

    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateClient).toHaveBeenCalledTimes(1));
    expect(api.updateClient.mock.calls[0][1].workStartDate).toBeUndefined(); // не менялась

    cleanup();
    api.updateClient.mockClear();
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByLabelText(/Дата начала работы/).value).toBe('2026-06-15'));
    fireEvent.change(screen.getByLabelText(/Дата начала работы/), { target: { value: '2026-07-01' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateClient).toHaveBeenCalledTimes(1));
    expect(api.updateClient.mock.calls[0][1].workStartDate).toBe('2026-07-01');
  });

  it('оператор: поле даты disabled с подсказкой, workStartDate в запрос не попадает, типы править можно', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('OPERATOR'));
    renderForm('/clients/5/edit');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: 'VIP' }).checked).toBe(true));

    const dateInput = screen.getByLabelText(/Дата начала работы/);
    expect(dateInput.disabled).toBe(true);
    expect(screen.getByText(/меняет только администратор/)).not.toBeNull();

    fireEvent.click(screen.getByRole('checkbox', { name: 'VIP' })); // ['NEWCOMER']
    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateClient).toHaveBeenCalledTimes(1));
    const body = api.updateClient.mock.calls[0][1];
    expect(body.clientTypes).toEqual(['NEWCOMER']);
    expect(body.workStartDate).toBeUndefined();
  });

  it('создание: пустой набор допустим ([]), дата уходит только у админа', async () => {
    localStorage.setItem('kcr.accessToken', tokenFor('ADMIN'));
    renderForm('/clients/new');
    await waitFor(() => expect(screen.getByRole('checkbox', { name: 'VIP' }).checked).toBe(false));

    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: 'abc99999' } });
    fireEvent.change(screen.getByLabelText(/ИНН/), { target: { value: '7707083893' } });
    fireEvent.change(screen.getByLabelText(/Название организации/), { target: { value: 'ООО Новый' } });
    fireEvent.change(screen.getByLabelText(/Дата начала работы/), { target: { value: '2026-12-01' } });
    fireEvent.click(screen.getByText('Сохранить'));

    await waitFor(() => expect(api.createClient).toHaveBeenCalledTimes(1));
    const body = api.createClient.mock.calls[0][0];
    expect(body.clientTypes).toEqual([]);
    expect(body.workStartDate).toBe('2026-12-01');
    expect(body.kcrCode).toBe('ABC99999');
  });
});

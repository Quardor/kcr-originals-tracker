import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import ImportRowEditForm from '@repo/components/ImportSessionView/ImportRowEditForm.jsx';

// «Тип клиента» в правке строки загрузки — мультивыбор; колонка файла может нести
// несколько значений через ',' или ';', в команду уходит массив clientTypes.
const api = vi.hoisted(() => ({
  updateImportSessionRow: vi.fn(),
}));
vi.mock('@repo/api/imports', () => api);

function clientCommand(overrides = {}) {
  return {
    kcrCode: 'ABC00002',
    inn: null,
    kpp: null,
    organizationName: null,
    internalId: null,
    clientTypes: null,
    kcrActive: null,
    kcrBlocked: null,
    tariff: null,
    ekbTravelTime: null,
    manager: null,
    flags: null,
    contactPerson: null,
    contactPhone: null,
    contactEmail: null,
    workStartDate: null,
    ...overrides,
  };
}

function row({ command = {}, problemFields } = {}) {
  return {
    id: 12,
    rowNo: 2,
    action: 'SKIPPED',
    kcrCode: 'ABC00002',
    message: null,
    clientCommand: clientCommand(command),
    ...(problemFields ? { problemFields } : {}),
  };
}

function renderForm(rowData) {
  return render(<ImportRowEditForm type="CLIENTS" row={rowData} problem={null} onSave={api.updateImportSessionRow} onSaved={() => {}} onCancel={() => {}} />);
}

const checkbox = (name) => screen.getByRole('checkbox', { name });

beforeEach(() => {
  api.updateImportSessionRow.mockResolvedValue({ id: 12, rowNo: 2, action: 'CREATE', message: null });
});

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('ImportRowEditForm: типы клиента мультивыбором', () => {
  it('список clientTypes команды предзаполняет чекбоксы; сохранение уходит массивом', async () => {
    renderForm(row({ command: { clientTypes: ['VIP', 'NEWCOMER'] } }));

    expect(checkbox('VIP').checked).toBe(true);
    expect(checkbox('Новичок').checked).toBe(true);
    expect(checkbox('Технологический партнёр').checked).toBe(false);
    expect(checkbox('Работает через маркетплейс').checked).toBe(false);

    fireEvent.click(checkbox('Технологический партнёр'));
    fireEvent.click(checkbox('Новичок')); // сняли
    fireEvent.click(screen.getByText('Сохранить'));

    await screen.findByText('Строка №2');
    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    const payload = api.updateImportSessionRow.mock.calls[0][0];
    expect(Array.isArray(payload.clientTypes)).toBe(true);
    expect([...payload.clientTypes].sort()).toEqual(['TECH_PARTNER', 'VIP']);
  });

  it('сырое значение файла с разделителями «,» и «;» разворачивается в чекбоксы', () => {
    renderForm(row({ problemFields: { clientTypes: 'VIP;WORKS_VIA_MP' } }));

    expect(checkbox('VIP').checked).toBe(true);
    expect(checkbox('Работает через маркетплейс').checked).toBe(true);
    expect(checkbox('Новичок').checked).toBe(false);
  });

  it('неизвестные значения файла игнорируются, известные из списка через запятую выбираются', () => {
    renderForm(row({ problemFields: { clientTypes: 'ЗАО, NEWCOMER, TECH_PARTNER' } }));

    expect(checkbox('Новичок').checked).toBe(true);
    expect(checkbox('Технологический партнёр').checked).toBe(true);
    expect(checkbox('VIP').checked).toBe(false);
  });

  it('пустой набор уходит в команду как null («не указан»)', async () => {
    renderForm(row({ command: { clientTypes: [] } }));

    expect(checkbox('VIP').checked).toBe(false);
    fireEvent.click(screen.getByText('Сохранить'));

    await screen.findByText('Строка №2');
    expect(api.updateImportSessionRow.mock.calls[0][0].clientTypes).toBeNull();
  });
});

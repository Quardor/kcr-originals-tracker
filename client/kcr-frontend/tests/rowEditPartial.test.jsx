import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import ImportSessionView from '@repo/components/ImportSessionView/ImportSessionView.jsx';

// Мокаем только сетевые функции модуля API; компоненты рендерим настоящие.
const api = vi.hoisted(() => ({
  previewClientsImport: vi.fn(),
  previewSnapshotsImport: vi.fn(),
  fetchImportSessions: vi.fn(),
  fetchImportSession: vi.fn(),
  fetchImportSessionRows: vi.fn(),
  updateImportSessionRow: vi.fn(),
  applyImportSession: vi.fn(),
  refreshImportSession: vi.fn(),
  discardImportSession: vi.fn(),
  downloadImportSessionFile: vi.fn(),
}));
vi.mock('@repo/api/imports', () => api);

// Строки ISSUE с частичной командой: все значения файла, кроме отклонённого поля (null).
const clientsDetail = {
  stale: false,
  session: {
    id: 77,
    importType: 'CLIENTS',
    status: 'PREVIEWED',
    fileName: 'k.xlsx',
    fileSize: 1000,
    createdByDisplayName: 'admin',
    createdAt: '2026-12-04T10:00:00Z',
    previewedAt: '2026-12-04T10:00:00Z',
    rowsTotal: 1,
    createCount: 0,
    updateCount: 0,
    unchangedCount: 0,
    unmatchedCount: 0,
    issueCount: 1,
    skippedSheets: [],
  },
};

const snapshotDetail = {
  stale: false,
  session: {
    id: 77,
    importType: 'SNAPSHOTS',
    status: 'PREVIEWED',
    fileName: 's.xlsx',
    fileSize: 1000,
    createdByDisplayName: 'admin',
    createdAt: '2026-12-04T10:00:00Z',
    previewedAt: '2026-12-04T10:00:00Z',
    rowsTotal: 1,
    createCount: 0,
    updateCount: 0,
    unchangedCount: 0,
    unmatchedCount: 0,
    issueCount: 1,
    skippedSheets: [],
  },
};

function clientCommand(overrides = {}) {
  return {
    kcrCode: null,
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

// ISSUE-строка с отклонённым «Код KCR» (клиенты)
const clientsCodeRowsPage = {
  content: [
    {
      id: 13,
      rowNo: 999,
      action: 'ISSUE',
      kcrCode: null,
      organizationName: 'Тестовая организация',
      sheet: 'Все КЦР',
      excelRow: 3,
      excelColumn: 'Код КЦР',
      message: "Все КЦР, строка 3, колонка Код КЦР — Value 'TST000' does not look like a KCR code",
      clientCommand: clientCommand({
        inn: '7707083893',
        organizationName: 'Тестовая организация',
        manager: 'Иванов',
      }),
    },
  ],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

// ISSUE-строка с отклонённым ИНН (клиенты)
const clientsInnRowsPage = {
  content: [
    {
      id: 14,
      rowNo: 5,
      action: 'ISSUE',
      kcrCode: 'ABC00004',
      organizationName: 'ООО Ромашка',
      sheet: 'Все КЦР',
      excelRow: 7,
      excelColumn: 'ИНН',
      message: "Все КЦР, строка 7, колонка ИНН — Value '12ab' does not look like an INN",
      clientCommand: clientCommand({
        kcrCode: 'ABC00004',
        organizationName: 'ООО Ромашка',
        manager: 'Петров',
      }),
    },
  ],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

// ISSUE-строка среза с пустым «Не передано»
const snapshotRowsPage = {
  content: [
    {
      id: 22,
      rowNo: 2,
      action: 'ISSUE',
      kcrCode: 'ABC00009',
      totalInFile: 10,
      message: "Value 'abc' is not a whole number",
      snapshotCommand: {
        kcrCode: 'ABC00009',
        reportingPeriod: '1 кв 2026',
        snapshotDate: '2026-10-20',
        totalDocuments: 10,
        notTransferredDocuments: null,
      },
    },
  ],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

const CLIENT_PAYLOAD_KEYS = [
  'kcrCode',
  'organizationName',
  'inn',
  'kpp',
  'clientTypes',
  'kcrActive',
  'kcrBlocked',
  'internalId',
  'tariff',
  'ekbTravelTime',
  'manager',
  'flags',
  'contactPerson',
  'contactPhone',
  'contactEmail',
  'workStartDate',
];

beforeEach(() => {
  vi.resetAllMocks();
  api.fetchImportSession.mockResolvedValue(clientsDetail);
  api.fetchImportSessionRows.mockResolvedValue(clientsCodeRowsPage);
  api.updateImportSessionRow.mockResolvedValue({ id: 13, rowNo: 999, action: 'CREATE', message: null });
});

afterEach(cleanup);

describe('ISSUE rows pre-fill the edit form from the partial command returned by the backend', () => {
  it('CLIENTS ISSUE row: the rejected KCR code starts empty, the rest of the file row is pre-filled; saving without the code flags only that field and is blocked', async () => {
    render(<ImportSessionView sessionId={77} initialDetail={clientsDetail} />);
    await screen.findByText('Тестовая организация'); // строки загрузились
    fireEvent.click(screen.getByText('Изменить'));
    await screen.findByText('Строка №999');

    // частичная команда: отклонённый код пуст, остальные поля файла подставлены
    expect(screen.getByLabelText(/Код KCR/).value).toBe('');
    expect(screen.getByLabelText(/Название/).value).toBe('Тестовая организация');
    expect(screen.getByLabelText(/ИНН/).value).toBe('7707083893');
    expect(screen.getByLabelText(/ФИО менеджера/).value).toBe('Иванов');

    // сохранение «как есть» — ошибка только под кодом, запроса нет
    fireEvent.click(screen.getByText('Сохранить'));
    const errors = await screen.findAllByText('Заполните поле');
    expect(errors).toHaveLength(1);
    expect(errors[0].closest('label').textContent).toContain('Код KCR');
    expect(api.updateImportSessionRow).not.toHaveBeenCalled();

    // ввели код — сохранение уходит со всеми 16 ключами частичной команды
    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: 'abc00003' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Строка №999: Создание');

    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    const [id, rowId, type, payload] = api.updateImportSessionRow.mock.calls[0];
    expect(id).toBe(77);
    expect(rowId).toBe(13);
    expect(type).toBe('CLIENTS');
    expect(Object.keys(payload).sort()).toEqual([...CLIENT_PAYLOAD_KEYS].sort());
    expect(payload).toEqual({
      kcrCode: 'ABC00003',
      organizationName: 'Тестовая организация',
      inn: '7707083893',
      kpp: null,
      clientTypes: null,
      kcrActive: null,
      kcrBlocked: null,
      internalId: null,
      tariff: null,
      ekbTravelTime: null,
      manager: 'Иванов',
      flags: null,
      contactPerson: null,
      contactPhone: null,
      contactEmail: null,
      workStartDate: null,
    });
  });

  it('CLIENTS ISSUE row with a rejected INN: INN is optional, so the form saves as is and sends inn null while the rest is pre-filled', async () => {
    api.fetchImportSessionRows.mockResolvedValue(clientsInnRowsPage);
    api.updateImportSessionRow.mockResolvedValue({ id: 14, rowNo: 5, action: 'UPDATE', message: null });
    render(<ImportSessionView sessionId={77} initialDetail={clientsDetail} />);
    await screen.findByText('ООО Ромашка'); // строки загрузились
    fireEvent.click(screen.getByText('Изменить'));
    await screen.findByText('Строка №5');

    expect(screen.getByLabelText(/Код KCR/).value).toBe('ABC00004');
    expect(screen.getByLabelText(/Название/).value).toBe('ООО Ромашка');
    expect(screen.getByLabelText(/ИНН/).value).toBe('');

    // ИНН необязателен: сохранение проходит без ошибок валидации
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Строка №5: Обновление');

    expect(screen.queryByText('Заполните поле')).toBeNull();
    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    expect(api.updateImportSessionRow).toHaveBeenCalledWith(77, 14, 'CLIENTS', {
      kcrCode: 'ABC00004',
      organizationName: 'ООО Ромашка',
      inn: null,
      kpp: null,
      clientTypes: null,
      kcrActive: null,
      kcrBlocked: null,
      internalId: null,
      tariff: null,
      ekbTravelTime: null,
      manager: 'Петров',
      flags: null,
      contactPerson: null,
      contactPhone: null,
      contactEmail: null,
      workStartDate: null,
    });
  });

  it('SNAPSHOTS ISSUE row: «Не передано» starts empty, blocks the save with «Заполните поле», and a filled value is sent with the snapshot payload', async () => {
    api.fetchImportSession.mockResolvedValue(snapshotDetail);
    api.fetchImportSessionRows.mockResolvedValue(snapshotRowsPage);
    api.updateImportSessionRow.mockResolvedValue({ id: 22, rowNo: 2, action: 'UPDATE', message: null });
    render(<ImportSessionView sessionId={77} initialDetail={snapshotDetail} />);
    await screen.findByRole('cell', { name: 'ABC00009' }); // строка среза загрузилась
    fireEvent.click(screen.getByText('Изменить'));
    await screen.findByText('Строка №2');

    expect(screen.getByLabelText(/Код KCR/).value).toBe('ABC00009');
    expect(screen.getByLabelText(/Всего \(файл\)/).value).toBe('10');
    expect(screen.getByLabelText(/Не передано/).value).toBe('');

    // сохранение «как есть» — ошибка только под «Не передано», запроса нет
    fireEvent.click(screen.getByText('Сохранить'));
    const errors = await screen.findAllByText('Заполните поле');
    expect(errors).toHaveLength(1);
    expect(errors[0].closest('label').textContent).toContain('Не передано');
    expect(api.updateImportSessionRow).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText(/Не передано/), { target: { value: '3' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Строка №2: Обновление');

    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    expect(api.updateImportSessionRow).toHaveBeenCalledWith(77, 22, 'SNAPSHOTS', {
      kcrCode: 'ABC00009',
      totalDocuments: 10,
      notTransferredDocuments: 3,
    });
  });

  it('rows table: the CLIENTS ISSUE row shows the organization name in «Название» and «—» in «Код KCR» (null code)', async () => {
    render(<ImportSessionView sessionId={77} initialDetail={clientsDetail} />);
    const nameCell = await screen.findByRole('cell', { name: 'Тестовая организация' });
    const tableRow = nameCell.closest('tr');
    const headerRow = screen.getByRole('columnheader', { name: 'Код KCR' }).closest('tr');

    expect(headerRow.cells[1].textContent).toBe('Код KCR');
    expect(headerRow.cells[3].textContent).toBe('Название');
    expect(tableRow.cells[0].textContent).toBe('999');
    expect(tableRow.cells[1].textContent).toBe('—'); // kcrCode null
    expect(tableRow.cells[2].textContent).toBe('Проблема');
    expect(nameCell).toBe(tableRow.cells[3]); // «Название»
    expect(tableRow.cells[4].textContent).toContain("Value 'TST000'"); // row.message показан
  });
});

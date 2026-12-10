import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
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

const detail = {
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
    rowsTotal: 3,
    createCount: 1,
    updateCount: 0,
    unchangedCount: 0,
    unmatchedCount: 0,
    issueCount: 2,
    skippedSheets: [],
  },
};

const rowsPage = {
  content: [
    {
      id: 11,
      rowNo: 1,
      action: 'CREATE',
      kcrCode: 'ABC00001',
      organizationName: 'Existing',
      message: null,
      clientCommand: { kcrCode: 'ABC00001', inn: '1111111111', organizationName: 'Existing' },
    },
    {
      id: 12,
      rowNo: 2,
      action: 'SKIPPED',
      kcrCode: 'ABC00002',
      organizationName: null,
      message: 'New client cannot be created without INN or organization name',
      clientCommand: {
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
        manager: 'Иванов',
        flags: ['a', 'b'],
        contactPerson: null,
        contactPhone: null,
        contactEmail: null,
        workStartDate: '2026-01-15',
      },
    },
    {
      id: 13,
      rowNo: 3,
      action: 'ISSUE',
      kcrCode: null,
      message: 'KCR code is missing',
      sheet: 'Лист1',
      excelRow: 15,
      excelColumn: 'B',
      clientCommand: null,
    },
  ],
  page: 0,
  size: 20,
  totalElements: 3,
  totalPages: 1,
};

// Ответ для запросов-бейджей (первая страница строк по действию).
const CREATE_CODES_PAGE = {
  content: [{ id: 11, rowNo: 1, action: 'CREATE', kcrCode: 'ABC00001' }],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};
const UNMATCHED_CODES_PAGE = {
  content: [{ id: 21, rowNo: 1, action: 'UNMATCHED', kcrCode: 'ZZZ00001' }],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

const snapshotRow = {
  id: 21,
  rowNo: 1,
  action: 'UNMATCHED',
  kcrCode: 'ZZZ00001',
  message: null,
  snapshotCommand: {
    kcrCode: 'ZZZ00001',
    reportingPeriod: '1 кв 2026',
    snapshotDate: '2026-10-20',
    totalDocuments: 10,
    notTransferredDocuments: 3,
  },
};

const snapshotDetail = {
  stale: false,
  session: {
    id: 77,
    importType: 'SNAPSHOTS',
    status: 'PREVIEWED',
    fileName: 's.xlsx',
    createdByDisplayName: 'admin',
    createdAt: '2026-12-04T10:00:00Z',
    rowsTotal: 1,
    createCount: 0,
    updateCount: 0,
    unchangedCount: 0,
    unmatchedCount: 1,
    issueCount: 0,
    skippedSheets: [],
  },
};

const snapshotRowsPage = {
  content: [snapshotRow],
  page: 0,
  size: 20,
  totalElements: 1,
  totalPages: 1,
};

function rowsEndpoint(id, { action } = {}) {
  if (action === 'UNMATCHED') return Promise.resolve(UNMATCHED_CODES_PAGE);
  if (action) return Promise.resolve(CREATE_CODES_PAGE);
  return Promise.resolve(rowsPage);
}

function rowsEndpointSnapshots(id, { action } = {}) {
  if (action) return Promise.resolve(UNMATCHED_CODES_PAGE);
  return Promise.resolve(snapshotRowsPage);
}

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

function renderClientsView({ onChange = () => {} } = {}) {
  return render(<ImportSessionView sessionId={77} initialDetail={detail} onChange={onChange} />);
}

async function openRowEditForm(buttonIndex) {
  const table = await screen.findByText('ABC00002'); // строки загрузились
  expect(table).toBeTruthy();
  fireEvent.click(screen.getAllByText('Изменить')[buttonIndex]);
  return screen.findByText(/^Строка №\d+$/);
}

beforeEach(() => {
  vi.resetAllMocks();
  api.fetchImportSession.mockResolvedValue(detail);
  api.fetchImportSessionRows.mockImplementation(rowsEndpoint);
  api.updateImportSessionRow.mockResolvedValue({ id: 12, rowNo: 2, action: 'CREATE', message: null });
});

afterEach(cleanup);

describe('row editing in the import session preview panel', () => {
  it('offers «Изменить» only on SKIPPED and ISSUE rows while PREVIEWED, and none when APPLIED', async () => {
    renderClientsView();
    await screen.findByText('ABC00002');
    const buttons = screen.getAllByText('Изменить');
    expect(buttons).toHaveLength(2);
    expect(buttons[0].closest('tr').cells[0].textContent).toBe('2'); // SKIPPED
    expect(buttons[0].closest('tr').textContent).toContain('Пропущено');
    expect(buttons[1].closest('tr').cells[0].textContent).toBe('3'); // ISSUE
    expect(buttons[1].closest('tr').textContent).toContain('Проблема');
    const createRow = screen
      .getAllByRole('row')
      .find((row) => row.cells?.length > 1 && row.cells[0].textContent === '1');
    expect(createRow.textContent).toContain('Создание');
    expect(createRow.textContent).not.toContain('Изменить');

    // applied-сессия: правка недоступна
    cleanup();
    const appliedDetail = { stale: false, session: { ...detail.session, status: 'APPLIED' } };
    api.fetchImportSession.mockResolvedValue(appliedDetail);
    render(<ImportSessionView sessionId={77} initialDetail={appliedDetail} />);
    await screen.findByText('ABC00002');
    expect(screen.queryAllByText('Изменить')).toHaveLength(0);
    expect(screen.queryByText('Правка')).toBeNull();
  });

  it('pre-fills the form from clientCommand (SKIPPED) and from empty command (ISSUE)', async () => {
    renderClientsView();
    await openRowEditForm(0); // SKIPPED, строка №2
    expect(screen.getByText('Строка №2')).toBeTruthy();
    expect(screen.getByLabelText(/Код KCR/).value).toBe('ABC00002');
    expect(screen.getByLabelText(/ФИО менеджера/).value).toBe('Иванов');
    expect(screen.getByLabelText(/Спец\. признаки/).value).toBe('a, b');
    expect(screen.getByLabelText(/Дата начала работы/).value).toBe('2026-01-15');

    fireEvent.click(screen.getByText('Отмена'));
    await waitFor(() => expect(screen.queryByText('Строка №2')).toBeNull());

    await openRowEditForm(1); // ISSUE, строка №3
    expect(screen.getByText('Строка №3')).toBeTruthy();
    expect(screen.getByLabelText(/Код KCR/).value).toBe('');
  });

  it('validates client fields client-side without calling the API', async () => {
    renderClientsView();
    await openRowEditForm(0);

    // пустой обязательный код
    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: '' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Заполните поле');

    // код в нижнем регистре и без цифр
    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: 'abc' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Код KCR — 3 латинские буквы и 5 цифр');

    // короткий ИНН
    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: 'ABC00002' } });
    fireEvent.change(screen.getByLabelText(/ИНН/), { target: { value: '123' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('ИНН — 10 или 12 цифр');

    // короткий КПП
    fireEvent.change(screen.getByLabelText(/ИНН/), { target: { value: '1111111111' } });
    fireEvent.change(screen.getByLabelText(/КПП/), { target: { value: '12' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('КПП — 9 цифр');

    expect(api.updateImportSessionRow).not.toHaveBeenCalled();
  });

  it('sends the upper-cased 16-key payload and refreshes the card after a valid save', async () => {
    const onChange = vi.fn();
    const refetched = { stale: false, session: { ...detail.session, issueCount: 1 } };
    api.fetchImportSession.mockResolvedValue(refetched);
    api.updateImportSessionRow.mockResolvedValue({ id: 12, rowNo: 2, action: 'CREATE', message: null });
    renderClientsView({ onChange });
    await openRowEditForm(0);

    fireEvent.change(screen.getByLabelText(/Код KCR/), { target: { value: 'abc00002' } });
    fireEvent.change(screen.getByLabelText(/Название/), { target: { value: 'Fixed Org' } });
    fireEvent.change(screen.getByLabelText(/ИНН/), { target: { value: '1234567890' } });
    fireEvent.click(screen.getByText('Сохранить'));

    await screen.findByText('Строка №2: Создание');

    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    const [id, rowId, type, payload] = api.updateImportSessionRow.mock.calls[0];
    expect(id).toBe(77);
    expect(rowId).toBe(12);
    expect(type).toBe('CLIENTS');
    expect(Object.keys(payload).sort()).toEqual([...CLIENT_PAYLOAD_KEYS].sort());
    expect(payload).toEqual({
      kcrCode: 'ABC00002',
      organizationName: 'Fixed Org',
      inn: '1234567890',
      kpp: null,
      clientTypes: null,
      kcrActive: null,
      kcrBlocked: null,
      internalId: null,
      tariff: null,
      ekbTravelTime: null,
      manager: 'Иванов',
      flags: ['a', 'b'],
      contactPerson: null,
      contactPhone: null,
      contactEmail: null,
      workStartDate: '2026-01-15',
    });

    // форма закрыта, карточка перечитана, onChange получил перечитанный detail
    expect(screen.queryByText('Строка №2')).toBeNull();
    expect(screen.queryByLabelText(/Код KCR/)).toBeNull();
    expect(api.fetchImportSession).toHaveBeenCalledTimes(1);
    expect(api.fetchImportSession).toHaveBeenCalledWith(77);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect(onChange.mock.calls[0][0]).toBe(refetched);
  });

  it('keeps the form open and shows the mapped server error on rejection', async () => {
    const onChange = vi.fn();
    api.updateImportSessionRow.mockRejectedValue(
      Object.assign(new Error('x'), { code: 'IMPORT_ROW_KCR_CODE_DUPLICATE' }),
    );
    renderClientsView({ onChange });
    await openRowEditForm(0);

    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Этот код KCR уже есть в другой строке загрузки');

    expect(screen.getByText('Строка №2')).toBeTruthy(); // форма осталась открыта
    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('edits snapshot rows: «Не передано» cannot exceed «Всего», valid save calls the snapshot endpoint', async () => {
    api.fetchImportSessionRows.mockImplementation(rowsEndpointSnapshots);
    api.updateImportSessionRow.mockResolvedValue({ id: 21, rowNo: 1, action: 'UNMATCHED', message: null });
    const onChange = vi.fn();
    render(<ImportSessionView sessionId={77} initialDetail={snapshotDetail} onChange={onChange} />);

    await screen.findByRole('cell', { name: 'ZZZ00001' }); // строка среза загрузилась
    fireEvent.click(screen.getAllByText('Изменить')[0]);
    await screen.findByText('Строка №1');

    expect(screen.getByLabelText(/Всего \(файл\)/).value).toBe('10');
    expect(screen.getByLabelText(/Не передано/).value).toBe('3');

    // 12 > 10 — клиентская валидация, без запроса
    fireEvent.change(screen.getByLabelText(/Не передано/), { target: { value: '12' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('«Не передано» не может быть больше «Всего»');
    expect(api.updateImportSessionRow).not.toHaveBeenCalled();

    fireEvent.change(screen.getByLabelText(/Не передано/), { target: { value: '3' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await waitFor(() => expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1));
    expect(api.updateImportSessionRow).toHaveBeenCalledWith(77, 21, 'SNAPSHOTS', {
      kcrCode: 'ZZZ00001',
      totalDocuments: 10,
      notTransferredDocuments: 3,
    });
  });
});

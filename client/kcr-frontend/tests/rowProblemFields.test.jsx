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

function session(importType) {
  return {
    id: 77,
    importType,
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
  };
}

const clientsDetail = { stale: false, session: session('CLIENTS') };
const snapshotDetail = { stale: false, session: session('SNAPSHOTS') };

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

// ISSUE-строки с картой problemFields: отбракованное поле команды пустое,
// сырое значение из файла приходит в problemFields.
const codeProblemRow = {
  id: 13,
  rowNo: 999,
  action: 'ISSUE',
  kcrCode: null,
  organizationName: 'Тестовая организация',
  sheet: 'Все КЦР',
  excelRow: 3,
  excelColumn: 'Код КЦР',
  message: "Value 'TST000' does not look like a KCR code",
  clientCommand: clientCommand({
    inn: '7707083893',
    organizationName: 'Тестовая организация',
    manager: 'Иванов',
  }),
  problemFields: { kcrCode: 'TST000' },
};

const twoProblemsRow = {
  id: 14,
  rowNo: 5,
  action: 'ISSUE',
  kcrCode: 'ABC00004',
  organizationName: 'ООО Ромашка',
  sheet: 'Все КЦР',
  excelRow: 7,
  excelColumn: 'ИНН',
  message: 'INN must consist of 10 or 12 digits',
  clientCommand: clientCommand({
    kcrCode: 'ABC00004',
    organizationName: 'ООО Ромашка',
    manager: 'Петров',
  }),
  problemFields: { inn: '12ab', clientTypes: 'ЗАО' },
};

const missingCodeRow = {
  id: 15,
  rowNo: 8,
  action: 'ISSUE',
  kcrCode: null,
  organizationName: 'Без кода',
  sheet: 'Все КЦР',
  excelRow: 9,
  excelColumn: 'Код КЦР',
  message: 'KCR code is missing',
  clientCommand: clientCommand({ inn: '7707083893', organizationName: 'Без кода' }),
  problemFields: { kcrCode: '' },
};

// Строка старого формата: карту problemFields API не отдавал.
const legacyRow = {
  id: 16,
  rowNo: 11,
  action: 'ISSUE',
  kcrCode: null,
  organizationName: 'Старая запись',
  sheet: 'Все КЦР',
  excelRow: 12,
  excelColumn: 'Код КЦР',
  message: 'KCR code is missing',
  clientCommand: clientCommand({ inn: '7707083893', organizationName: 'Старая запись' }),
};

const snapshotCounterRow = {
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
  problemFields: { notTransferredDocuments: 'abc' },
};

function page(row) {
  return { content: [row], page: 0, size: 20, totalElements: 1, totalPages: 1 };
}

function labelOf(matcher) {
  return screen.getByLabelText(matcher).closest('label');
}

async function openForm(row, detail = clientsDetail) {
  api.fetchImportSession.mockResolvedValue(detail);
  api.fetchImportSessionRows.mockResolvedValue(page(row));
  render(<ImportSessionView sessionId={77} initialDetail={detail} />);
  await screen.findByText('Изменить');
  fireEvent.click(screen.getByText('Изменить'));
  await screen.findByText(`Строка №${row.rowNo}`);
}

beforeEach(() => {
  vi.resetAllMocks();
  api.updateImportSessionRow.mockResolvedValue({ id: 13, rowNo: 999, action: 'CREATE', message: null });
});

afterEach(cleanup);

describe('problem fields of an ISSUE row are filled with the file value and highlighted', () => {
  it('CLIENTS: the rejected KCR code is pre-filled with the file value, highlighted and explained; saving as is is blocked', async () => {
    await openForm(codeProblemRow);

    const codeInput = screen.getByLabelText(/Код KCR/);
    expect(codeInput.value).toBe('TST000');
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «TST000»')).toBeTruthy();
    expect(screen.getByLabelText(/Название/).value).toBe('Тестовая организация');
    expect(labelOf(/Название/).className).toBe('field');
    expect(screen.getByLabelText(/ИНН/).value).toBe('7707083893');
    expect(document.querySelectorAll('label.field-problem')).toHaveLength(1);
    expect(screen.queryByText('В файле поле пустое')).toBeNull();

    // значение «как есть» не проходит проверку — запроса нет, ошибка под полем
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Код KCR — 3 латинские буквы и 5 цифр');
    expect(api.updateImportSessionRow).not.toHaveBeenCalled();

    fireEvent.change(codeInput, { target: { value: 'abc00003' } });
    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Строка №999: Создание');
    expect(api.updateImportSessionRow).toHaveBeenCalledTimes(1);
    const [id, rowId, type, payload] = api.updateImportSessionRow.mock.calls[0];
    expect([id, rowId, type]).toEqual([77, 13, 'CLIENTS']);
    expect(payload.kcrCode).toBe('ABC00003');
    expect(payload.inn).toBe('7707083893');
  });

  it('CLIENTS: a rejected field is highlighted while its value fails validation; unknown types cannot prefill the checkboxes and an optional empty value stays clean', async () => {
    await openForm(twoProblemsRow);

    expect(screen.getByLabelText(/ИНН/).value).toBe('12ab');
    expect(labelOf(/ИНН/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «12ab»')).toBeTruthy();
    // «ЗАО» не помещается в набор чекбоксов, поле необязательное:
    // пустой набор валиден — подсветки и подсказки нет
    const typesField = screen.getByRole('checkbox', { name: 'VIP' }).closest('div.field');
    expect(typesField.className).toBe('field');
    expect(screen.queryByText('Значение из файла: «ЗАО»')).toBeNull();
    expect(labelOf(/Код KCR/).className).toBe('field');
    expect(document.querySelectorAll('label.field-problem')).toHaveLength(1);
  });

  it('CLIENTS: a value missing in the file leaves the field empty, highlighted, with an explicit hint', async () => {
    await openForm(missingCodeRow);

    expect(screen.getByLabelText(/Код KCR/).value).toBe('');
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('В файле поле пустое')).toBeTruthy();
  });

  it('SNAPSHOTS: a non-numeric «Не передано» is pre-filled as is and highlighted; saving as is is blocked', async () => {
    await openForm(snapshotCounterRow, snapshotDetail);

    expect(screen.getByLabelText(/Не передано/).value).toBe('abc');
    expect(labelOf(/Не передано/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «abc»')).toBeTruthy();
    expect(labelOf(/Код KCR/).className).toBe('field');
    expect(screen.getByLabelText(/Всего \(файл\)/).value).toBe('10');

    fireEvent.click(screen.getByText('Сохранить'));
    await screen.findByText('Введите целое число от 0');
    expect(api.updateImportSessionRow).not.toHaveBeenCalled();
  });

  it('a row without problemFields (older staging format) is pre-filled from the command only, without highlights', async () => {
    await openForm(legacyRow);

    expect(screen.getByLabelText(/Код KCR/).value).toBe('');
    expect(labelOf(/Код KCR/).className).toBe('field');
    expect(screen.getByLabelText(/Название/).value).toBe('Старая запись');
    expect(document.querySelectorAll('label.field-problem')).toHaveLength(0);
    expect(screen.queryByText(/Значение из файла/)).toBeNull();
    expect(screen.queryByText('В файле поле пустое')).toBeNull();
  });

  it('typing a valid KCR code clears the highlight and the hint; breaking it again restores both', async () => {
    await openForm(codeProblemRow);

    const codeInput = screen.getByLabelText(/Код KCR/);
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «TST000»')).toBeTruthy();

    fireEvent.change(codeInput, { target: { value: 'ABC00003' } });
    expect(labelOf(/Код KCR/).className).toBe('field');
    expect(screen.queryByText('Значение из файла: «TST000»')).toBeNull();

    fireEvent.change(codeInput, { target: { value: 'XYZ' } });
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «TST000»')).toBeTruthy();
  });

  it('clearing an optional problem field (ИНН) removes the highlight', async () => {
    await openForm(twoProblemsRow);

    expect(labelOf(/ИНН/).className).toBe('field field-problem');
    expect(screen.getByText('Значение из файла: «12ab»')).toBeTruthy();
    const typesField = screen.getByRole('checkbox', { name: 'VIP' }).closest('div.field');
    expect(typesField.className).toBe('field');
    expect(screen.queryByText('Значение из файла: «ЗАО»')).toBeNull();

    fireEvent.change(screen.getByLabelText(/ИНН/), { target: { value: '' } });
    expect(labelOf(/ИНН/).className).toBe('field');
    expect(screen.queryByText('Значение из файла: «12ab»')).toBeNull();
    expect(typesField.className).toBe('field');
  });

  it('an emptied required problem field stays highlighted', async () => {
    await openForm(missingCodeRow);

    const codeInput = screen.getByLabelText(/Код KCR/);
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('В файле поле пустое')).toBeTruthy();

    fireEvent.change(codeInput, { target: { value: 'ABC00009' } });
    expect(labelOf(/Код KCR/).className).toBe('field');
    expect(screen.queryByText('В файле поле пустое')).toBeNull();

    fireEvent.change(codeInput, { target: { value: '' } });
    expect(labelOf(/Код KCR/).className).toBe('field field-problem');
    expect(screen.getByText('В файле поле пустое')).toBeTruthy();
  });
});

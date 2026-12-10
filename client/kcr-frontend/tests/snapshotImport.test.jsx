import { afterEach, describe, it, expect, vi, beforeEach } from 'vitest';
import { cleanup, render, screen, fireEvent, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import ImportPage from '@repo/pages/ImportPage/ImportPage.jsx';
import { errorMessage } from '@repo/api/errors';

const { apiFetch } = vi.hoisted(() => ({ apiFetch: vi.fn() }));
vi.mock('@repo/api/client', () => ({ apiFetch: (...args) => apiFetch(...args) }));

const XLSX_TYPE = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';
const QUERY = new URLSearchParams({ snapshotDate: '2026-10-20', reportingPeriod: '1 кв 2026' }).toString();

// Текущее поведение: preview создаёт сессию загрузки → ImportSessionDetailResponse;
// snapshotDate/reportingPeriod живут в сессии, apply идёт на /import/sessions/{id}/apply.
const SESSION_ID = 77;
const PREVIEWED_SESSION = {
  id: SESSION_ID,
  importType: 'SNAPSHOTS',
  status: 'PREVIEWED',
  fileName: 'snapshots.xlsx',
  fileSizeBytes: 1000,
  createdByDisplayName: 'admin',
  createdAt: '2026-12-08T10:00:00Z',
  reportingPeriod: '1 кв 2026',
  snapshotDate: '2026-10-20',
  rowsTotal: 0,
  createCount: 0,
  updateCount: 0,
  unchangedCount: 0,
  unmatchedCount: 0,
  issueCount: 0,
  skippedSheets: [],
};
const APPLIED_SESSION = {
  ...PREVIEWED_SESSION,
  status: 'APPLIED',
  appliedByDisplayName: 'admin',
  appliedAt: '2026-12-08T10:05:00Z',
};
const PREVIEW_DETAIL = { stale: false, session: PREVIEWED_SESSION };
const EMPTY_ROWS_PAGE = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

// Маршрутизация мока по URL: preview → карточка сессии, /rows → пустая страница строк,
// /apply → применённая сессия.
function mockImportApi() {
  apiFetch.mockImplementation((url, init = {}) => {
    if (url.includes('/rows')) return Promise.resolve(EMPTY_ROWS_PAGE);
    if (url.endsWith('/apply')) return Promise.resolve(APPLIED_SESSION);
    if (url.includes('/snapshots/preview')) return Promise.resolve(PREVIEW_DETAIL);
    return Promise.resolve({});
  });
}

function openSnapshotsTab() {
  // ImportPage рендерит <Link> (react-router): при монтировании нужен Router-контекст.
  const view = render(
    <MemoryRouter>
      <ImportPage />
    </MemoryRouter>
  );
  fireEvent.click(screen.getByText('Срезы передачи'));
  return view;
}

function chooseFile() {
  const input = document.querySelector('input[type="file"]');
  fireEvent.change(input, {
    target: { files: [new File(['book'], 'snapshots.xlsx', { type: XLSX_TYPE })] },
  });
}

function chooseDate() {
  fireEvent.change(document.querySelector('input[type="date"]'), { target: { value: '2026-10-20' } });
}

function choosePeriod(value) {
  fireEvent.change(screen.getByPlaceholderText('1 кв 2026'), { target: { value } });
}

describe('snapshot import with a typed reporting period decoupled from the sheet name', () => {
  beforeEach(() => {
    apiFetch.mockReset();
  });

  afterEach(cleanup);

  it('has the reporting period field on the snapshots tab', () => {
    openSnapshotsTab();
    expect(screen.getByText('Отчётный период')).toBeTruthy();
    expect(screen.getByPlaceholderText('1 кв 2026')).toBeTruthy();
    expect(screen.getByText('Дата среза')).toBeTruthy();
    expect(screen.getByText(/независимо от имени/)).toBeTruthy();
  });

  it('requires the reporting period without tying it to the sheet name', async () => {
    openSnapshotsTab();
    chooseFile();
    chooseDate();
    fireEvent.click(screen.getByText('Предпросмотр'));
    await screen.findByText('Укажите отчётный период');
    expect(apiFetch).not.toHaveBeenCalled();
  });

  it('sends preview with the snapshot date and the typed period', async () => {
    mockImportApi();
    openSnapshotsTab();
    chooseFile();
    chooseDate();
    choosePeriod('  1 кв 2026  ');
    fireEvent.click(screen.getByText('Предпросмотр'));
    await waitFor(() => expect(apiFetch).toHaveBeenCalledTimes(1));
    const [url, init] = apiFetch.mock.calls[0];
    expect(url).toBe(`/import/snapshots/preview?${QUERY}`);
    expect(init.method).toBe('POST');
    expect(init.formData.get('file').name).toBe('snapshots.xlsx');
    // предпросмотр создаёт карточку сессии (счётчики пустого среза)
    await screen.findByText('snapshots.xlsx');
    await screen.findByText('Всего строк');
    expect(screen.queryByText(/Пропущен/)).toBeNull();
  });

  it('still requires the snapshot date', async () => {
    openSnapshotsTab();
    chooseFile();
    choosePeriod('1 кв 2026');
    fireEvent.click(screen.getByText('Предпросмотр'));
    await screen.findByText('Укажите дату среза');
    expect(apiFetch).not.toHaveBeenCalled();
  });

  it('sends apply with the snapshot date and the typed period after a preview', async () => {
    mockImportApi();
    openSnapshotsTab();
    chooseFile();
    chooseDate();
    choosePeriod('1 кв 2026');
    fireEvent.click(screen.getByText('Предпросмотр'));
    // карточка сессии создана предпросмотром
    await screen.findByText('snapshots.xlsx');
    fireEvent.click(screen.getByText('Подтвердить'));
    await screen.findByText(/Применил:/);
    // вызовы: preview → строки карточки → apply
    expect(apiFetch.mock.calls[2][0]).toBe(`/import/sessions/${SESSION_ID}/apply`);
    expect(apiFetch.mock.calls[2][1].method).toBe('POST');
    // snapshotDate/reportingPeriod в apply не дублируются — они привязаны к сессии на preview
    expect(apiFetch.mock.calls[0][0]).toBe(`/import/snapshots/preview?${QUERY}`);
    expect(apiFetch.mock.calls[2][0]).not.toContain('snapshotDate');
    expect(screen.queryByText(/Пропущен/)).toBeNull();
  });

  it('maps the single-sheet error to a Russian text', () => {
    expect(errorMessage({ code: 'IMPORT_SINGLE_SHEET_REQUIRED' })).toBe('Файл срезов должен содержать ровно один лист');
  });
});

import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import HistoryFeed from '@repo/components/HistoryFeed/HistoryFeed.jsx';
import ImportSessionsPage from '@repo/pages/ImportSessionsPage/ImportSessionsPage.jsx';

const eventsApi = vi.hoisted(() => ({ fetchEvents: vi.fn() }));
vi.mock('@repo/api/events', () => eventsApi);

const importsApi = vi.hoisted(() => ({
  fetchImportSessions: vi.fn(),
  applyImportSession: vi.fn(),
  discardImportSession: vi.fn(),
  downloadImportSessionFile: vi.fn(),
}));
vi.mock('@repo/api/imports', () => importsApi);

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('HistoryFeed: автор события в display name', () => {
  it('показывает authorDisplayName, а без автора — «Система»', async () => {
    eventsApi.fetchEvents.mockResolvedValue({
      content: [
        { id: 1, type: 'STAGE_CHANGED', authorDisplayName: 'Мария Петрова', createdAt: '2026-12-04T10:00:00Z' },
        { id: 2, type: 'COMMENT', createdAt: '2026-12-03T09:00:00Z' },
      ],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    });
    const { container } = render(
      <MemoryRouter>
        <HistoryFeed clientId={501} />
      </MemoryRouter>
    );
    await waitFor(() => {
      expect(container.querySelectorAll('.event-meta')).toHaveLength(2);
    });
    const metas = Array.from(container.querySelectorAll('.event-meta')).map((el) => el.textContent);
    expect(metas).toEqual(['Мария Петрова', 'Система']);
    expect(eventsApi.fetchEvents).toHaveBeenCalledWith(501, { page: 0, size: 20 });
  });
});

describe('ImportSessionsPage: пользователи срезов в display name', () => {
  it('в таблице createdByDisplayName/appliedByDisplayName/rejectedByDisplayName', async () => {
    const base = { importType: 'CLIENTS', fileSizeBytes: 1000, rowsTotal: 3, createCount: 1, updateCount: 0, unmatchedCount: 0, issueCount: 0 };
    importsApi.fetchImportSessions.mockResolvedValue({
      content: [
        { ...base, id: 1, status: 'PREVIEWED', fileName: 'a.xlsx', createdByDisplayName: 'Мария Петрова', createdAt: '2026-12-04T10:00:00Z' },
        { ...base, id: 2, status: 'APPLIED', fileName: 'b.xlsx', createdByDisplayName: 'Мария Петрова', createdAt: '2026-12-03T10:00:00Z', appliedByDisplayName: 'Ольга Петрова', appliedAt: '2026-12-03T11:00:00Z' },
        { ...base, id: 3, status: 'REJECTED', fileName: 'c.xlsx', createdByDisplayName: 'Иван Сидоров', createdAt: '2026-12-02T10:00:00Z', rejectedByDisplayName: 'Иван Сидоров', rejectedAt: '2026-12-02T12:00:00Z' },
      ],
      page: 0,
      size: 20,
      totalElements: 3,
      totalPages: 1,
    });
    const { container } = render(
      <MemoryRouter initialEntries={['/import/sessions']}>
        <ImportSessionsPage />
      </MemoryRouter>
    );
    await waitFor(() => {
      expect(container.querySelectorAll('tbody tr')).toHaveLength(3);
    });
    const rows = Array.from(container.querySelectorAll('tbody tr')).map((tr) => tr.textContent);
    expect(rows[0]).toContain('Мария Петрова');
    expect(rows[1]).toContain('Ольга Петрова');
    expect(rows[2]).toContain('Иван Сидоров (отменил)');
    // старых полей в DOM быть не должно — только отображаемые имена
    expect(container.textContent).not.toContain('undefined');
  });
});

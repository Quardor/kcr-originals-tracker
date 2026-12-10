import { afterEach, describe, expect, it, vi } from 'vitest';
import { updateImportSessionRow } from '@repo/api/imports'; // настоящий модуль, без vi.mock

// client.js: без токена в localStorage заголовок Authorization не ставится;
// apiFetch сериализует body как JSON и ставит Content-Type: application/json.
describe('updateImportSessionRow talks to the REST endpoint', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('PUTs JSON to /import/sessions/{id}/rows/{rowId}/client for CLIENTS', async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, status: 200, json: async () => ({ id: 12 }) });
    vi.stubGlobal('fetch', fetchMock);

    await updateImportSessionRow(77, 12, 'CLIENTS', { kcrCode: 'ABC00002' });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url.endsWith('/import/sessions/77/rows/12/client')).toBe(true);
    expect(init.method).toBe('PUT');
    expect(init.headers['Content-Type']).toBe('application/json');
    expect(JSON.parse(init.body)).toEqual({ kcrCode: 'ABC00002' });
  });

  it('PUTs JSON to /import/sessions/{id}/rows/{rowId}/snapshot for SNAPSHOTS', async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true, status: 200, json: async () => ({ id: 21 }) });
    vi.stubGlobal('fetch', fetchMock);

    await updateImportSessionRow(77, 21, 'SNAPSHOTS', { kcrCode: 'ZZZ00001', totalDocuments: 10 });

    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url.endsWith('/import/sessions/77/rows/21/snapshot')).toBe(true);
    expect(init.method).toBe('PUT');
    expect(JSON.parse(init.body)).toEqual({ kcrCode: 'ZZZ00001', totalDocuments: 10 });
  });
});

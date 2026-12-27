import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchEvents } from '@repo/api/events';
import { fetchCallList } from '@repo/api/worklist';

// Слой api: параметры пагинации/фильтра попадают в query string; пустые значения — нет.
const clientApi = vi.hoisted(() => ({ apiFetch: vi.fn() }));
vi.mock('@repo/api/client', () => clientApi);

afterEach(() => {
  vi.clearAllMocks();
});

describe('api/events.js: query сборка type', () => {
  it('type попадает в URL, без type параметра нет', async () => {
    clientApi.apiFetch.mockResolvedValue({ content: [] });
    await fetchEvents(501, { page: 1, size: 50, type: 'LETTER_SENT' });
    expect(clientApi.apiFetch).toHaveBeenCalledWith(
      '/clients/501/events?page=1&size=50&type=LETTER_SENT'
    );

    await fetchEvents(501, { page: 0, size: 20 });
    expect(clientApi.apiFetch).toHaveBeenLastCalledWith('/clients/501/events?page=0&size=20');
  });
});

describe('api/worklist.js: query сборка page/size', () => {
  it('fetchCallList передаёт page и size; без аргументов — дефолтные 0/20', async () => {
    clientApi.apiFetch.mockResolvedValue({ clients: [] });
    await fetchCallList({ page: 2, size: 50 });
    expect(clientApi.apiFetch).toHaveBeenCalledWith('/worklist/call-list?page=2&size=50');

    await fetchCallList();
    expect(clientApi.apiFetch).toHaveBeenLastCalledWith('/worklist/call-list?page=0&size=20');
  });
});

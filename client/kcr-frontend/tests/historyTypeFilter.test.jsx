import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import HistoryFeed from '@repo/components/HistoryFeed/HistoryFeed.jsx';

// Фильтр истории по типу события: GET /clients/{id}/events?type=…; «Все события» —
// значение по умолчанию без параметра type; смена фильтра возвращает на страницу 0.
const eventsApi = vi.hoisted(() => ({ fetchEvents: vi.fn() }));
vi.mock('@repo/api/events', () => eventsApi);

function makePage(page = 0) {
  return {
    content: Array.from({ length: 20 }, (_, i) => ({
      id: page * 20 + i + 1,
      type: i % 2 === 0 ? 'CALL' : 'COMMENT',
      createdAt: '2026-12-04T10:00:00Z',
    })),
    page,
    size: 20,
    totalElements: 45,
    totalPages: 3,
  };
}

// Заглушка возвращает ту страницу, которую запросил компонент
function stubEchoingPage() {
  eventsApi.fetchEvents.mockImplementation((_clientId, { page = 0 } = {}) =>
    Promise.resolve(makePage(page))
  );
}

function renderFeed() {
  return render(
    <MemoryRouter>
      <HistoryFeed clientId={501} />
    </MemoryRouter>
  );
}

function filterSelect() {
  return screen.getByRole('combobox', { name: 'Тип событий' });
}

function optionNames() {
  return Array.from(filterSelect().options).map((o) => o.textContent);
}

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('HistoryFeed: фильтр по типу события', () => {
  it('по умолчанию «Все события» без параметра type; в списке все типы событий', async () => {
    stubEchoingPage();
    renderFeed();
    await waitFor(() => expect(eventsApi.fetchEvents).toHaveBeenCalled());

    expect(filterSelect().value).toBe('');
    expect(screen.getByRole('option', { name: 'Все события' }).selected).toBe(true);
    expect(optionNames()).toEqual([
      'Все события',
      'Звонок',
      'Письмо отправлено',
      'Комментарий',
      'Смена этапа',
      'Ответственный',
      'Импорт',
      'Претензия',
      'Санкция',
    ]);
    expect(eventsApi.fetchEvents).toHaveBeenCalledWith(501, { page: 0, size: 20 });
  });

  it('выбор типа передаёт type в запрос и остаётся выбранным', async () => {
    stubEchoingPage();
    renderFeed();
    await waitFor(() => expect(eventsApi.fetchEvents).toHaveBeenCalled());

    fireEvent.change(filterSelect(), { target: { value: 'CALL' } });
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, { page: 0, size: 20, type: 'CALL' })
    );
    expect(filterSelect().value).toBe('CALL');
    expect(screen.getByRole('option', { name: 'Звонок' }).selected).toBe(true);

    fireEvent.change(filterSelect(), { target: { value: 'SANCTION' } });
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, {
        page: 0,
        size: 20,
        type: 'SANCTION',
      })
    );
  });

  it('возврат на «Все события» снова отправляет запрос без type', async () => {
    stubEchoingPage();
    renderFeed();
    await waitFor(() => expect(eventsApi.fetchEvents).toHaveBeenCalled());

    fireEvent.change(filterSelect(), { target: { value: 'CLAIM' } });
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, { page: 0, size: 20, type: 'CLAIM' })
    );
    fireEvent.change(filterSelect(), { target: { value: '' } });
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, { page: 0, size: 20 })
    );
  });

  it('смена фильтра со страницы 2 возвращает на страницу 0', async () => {
    stubEchoingPage();
    const { container } = renderFeed();
    await waitFor(() => expect(screen.getByRole('button', { name: '2' })).not.toBeNull());

    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, { page: 1, size: 20 })
    );
    await waitFor(() =>
      expect(container.querySelector('.pagination-page.is-current').textContent).toBe('2')
    );

    fireEvent.change(filterSelect(), { target: { value: 'COMMENT' } });
    await waitFor(() =>
      expect(eventsApi.fetchEvents).toHaveBeenLastCalledWith(501, {
        page: 0,
        size: 20,
        type: 'COMMENT',
      })
    );
    await waitFor(() =>
      expect(container.querySelector('.pagination-page.is-current').textContent).toBe('1')
    );
  });
});

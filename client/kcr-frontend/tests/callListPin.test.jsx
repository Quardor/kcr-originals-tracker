import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import {
  callList45,
  callList45Summary,
  prioritizeCriteria,
  prioritizeCriteriaChips,
} from '../tests-local/callListFixtures.js';

// Конвейер «По описанию» на реальной странице: описание → prioritize → { criteria } →
// общий предпросмотр → закрепление ровно тем же объектом критериев. Числа (N, totalClients)
// берутся из фикстур, а не из вывода страницы.
const worklistApi = vi.hoisted(() => ({
  fetchTodayWorklist: vi.fn(),
  previewCallList: vi.fn(),
  generateCallList: vi.fn(),
  fetchCallList: vi.fn(),
  clearCallList: vi.fn(),
}));
vi.mock('@repo/api/worklist', () => worklistApi);

const clientsApi = vi.hoisted(() => ({
  fetchClients: vi.fn(),
  takeClient: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const aiApi = vi.hoisted(() => ({
  prioritize: vi.fn(),
  exportXlsx: vi.fn(),
}));
vi.mock('@repo/api/ai', () => aiApi);

const ADMIN_TOKEN = (() => {
  const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: 'ADMIN' }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
})();

const PROMPT = '  не VIP, непередано больше 25%, ещё не в работе  ';
const N = callList45.length; // число клиентов в заглушке предпросмотра
const TOTAL = callList45Summary.totalClients;
const GENERATE_BUTTON = `Составить список (${N} клиентов)`;
const PREVIEW_HEADING = `Предпросмотр · ${N}`;
const FILTER_PREVIEW_COLUMNS = [
  'Клиент / ИНН',
  'Всего док.',
  'Не передано',
  '% непереданных',
  'Динамика',
  'Этап работы',
  'Ответственный',
];

function renderPage(initialEntries = ['/call-list']) {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={initialEntries}>
        <CallListPage />
      </MemoryRouter>
    </AuthProvider>
  );
}

// Вариант 1: режим «По описанию» открыт редиректом /ai/prioritize (location.state).
async function openPromptViaState() {
  const view = renderPage([{ pathname: '/call-list', state: { tab: 'compose', mode: 'prompt' } }]);
  await screen.findByRole('radio', { name: 'По описанию' });
  return view;
}

// Вариант 2: режим «По описанию» открыт кликом по переключателю способа отбора.
async function openPromptViaSwitch() {
  const view = renderPage();
  await screen.findByRole('tab', { name: `Закреплённый список · ${TOTAL}` });
  fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
  fireEvent.click(screen.getByRole('radio', { name: 'По описанию' }));
  await screen.findByRole('textbox', { name: 'Кого обзвонить' });
  return view;
}

// Ввести описание и подобрать: предпросмотр должен прийти по критериям из ответа ml.
async function submitPrompt() {
  aiApi.prioritize.mockResolvedValueOnce({ criteria: prioritizeCriteria });
  fireEvent.change(await screen.findByRole('textbox', { name: 'Кого обзвонить' }), {
    target: { value: PROMPT },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));
  await screen.findByText(PREVIEW_HEADING);
}

beforeEach(() => {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
  worklistApi.fetchCallList.mockResolvedValue(callList45Summary);
  worklistApi.previewCallList.mockResolvedValue(callList45);
  worklistApi.generateCallList.mockResolvedValue(callList45Summary);
  worklistApi.clearCallList.mockResolvedValue({});
  worklistApi.fetchTodayWorklist.mockResolvedValue({ totalElements: 2, content: [] });
  clientsApi.fetchClients.mockResolvedValue({
    content: [],
    page: 0,
    size: 20,
    totalElements: 0,
    totalPages: 0,
  });
  clientsApi.takeClient.mockResolvedValue({});
  aiApi.prioritize.mockResolvedValue({ criteria: prioritizeCriteria });
  aiApi.exportXlsx.mockResolvedValue(undefined);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('CallListPage: «По описанию» → предпросмотр', () => {
  it.each([
    ['через location.state.mode = "prompt"', openPromptViaState],
    ['кликом по переключателю «По описанию»', openPromptViaSwitch],
  ])('полный путь %s: previewCallList(criteria) → «Предпросмотр · N» → generateCallList(те же criteria)', async (_name, open) => {
    const { container } = await open();
    await submitPrompt();

    // предпросмотр вызван один раз ровно с объектом criteria из ответа ml
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);
    expect(worklistApi.previewCallList.mock.calls[0][0]).toEqual(prioritizeCriteria);

    // карточка условий с чипами, под ней — общий блок предпросмотра
    expect(screen.getByText('Критерии выборки')).not.toBeNull();
    const chips = Array.from(container.querySelectorAll('.chip.chip-static')).map((c) => c.textContent);
    expect(chips).toEqual(prioritizeCriteriaChips);
    const criteriaCard = screen.getByText('Критерии выборки').closest('.card');
    const tableCard = container.querySelector('.table-card');
    expect(tableCard).not.toBeNull();
    expect(criteriaCard.compareDocumentPosition(tableCard) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();

    // заголовок и таблица — те же, что у предпросмотра по фильтрам
    expect(container.querySelector('.table-card-head h2').textContent).toBe(PREVIEW_HEADING);
    const ths = container.querySelectorAll('.table-card thead th');
    expect(Array.from(ths).map((th) => th.textContent.trim())).toEqual(FILTER_PREVIEW_COLUMNS);
    expect(container.querySelectorAll('.table-card tbody tr')).toHaveLength(20); // первая страница из 45

    // закрепление — ровно тот объект criteria, что ушёл в предпросмотр
    fireEvent.click(screen.getByRole('button', { name: GENERATE_BUTTON }));
    await screen.findByRole('status');
    expect(worklistApi.generateCallList).toHaveBeenCalledTimes(1);
    expect(worklistApi.generateCallList.mock.calls[0][0]).toEqual(
      worklistApi.previewCallList.mock.calls[0][0]
    );
    expect(worklistApi.generateCallList.mock.calls[0][0]).toEqual(prioritizeCriteria);

    // вкладка «Закреплённый список» активна, статус с totalClients из фикстуры
    expect(screen.getByRole('tab', { name: `Закреплённый список · ${TOTAL}` }).getAttribute('aria-selected')).toBe('true');
    const status = screen.getByRole('status');
    expect(status.textContent).toContain('Список на обзвон успешно составлен и закреплён для всех операторов!');
    expect(status.textContent).toContain(`Клиентов в списке: ${TOTAL}`);
  });

  it('пока идёт предпросмотр: «Формирование предпросмотра списка…»', async () => {
    await openPromptViaState();
    worklistApi.previewCallList.mockImplementationOnce(() => new Promise(() => {}));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    expect(await screen.findByText('Формирование предпросмотра списка…')).not.toBeNull();
    expect(screen.queryByRole('button', { name: GENERATE_BUTTON })).toBeNull();
  });

  it('пока идёт закрепление: «Закрепляем…» и кнопка недоступна', async () => {
    await openPromptViaState();
    await submitPrompt();
    worklistApi.generateCallList.mockImplementationOnce(() => new Promise(() => {}));

    fireEvent.click(screen.getByRole('button', { name: GENERATE_BUTTON }));
    const pinning = await screen.findByRole('button', { name: 'Закрепляем…' });
    expect(pinning.disabled).toBe(true);
    expect(worklistApi.generateCallList).toHaveBeenCalledTimes(1);
  });
});

describe('CallListPage: ошибки конвейера «По описанию»', () => {
  it('previewCallList отклонился: [role=alert], остаёмся на «Составить список», generateCallList не вызывался', async () => {
    const { container } = await openPromptViaState();
    worklistApi.previewCallList.mockRejectedValueOnce(new Error('предпросмотр сорвался'));
    fireEvent.change(await screen.findByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('предпросмотр сорвался');
    expect(screen.getByRole('tab', { name: 'Составить список' }).getAttribute('aria-selected')).toBe('true');
    expect(worklistApi.generateCallList).not.toHaveBeenCalled();
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');
    // условия остались — можно править описание и пробовать снова
    expect(screen.getByText('Критерии выборки')).not.toBeNull();
  });

  it('generateCallList отклонился: [role=alert], остаёмся на «Составить список», предпросмотр на месте', async () => {
    const { container } = await openPromptViaState();
    await submitPrompt();
    worklistApi.generateCallList.mockRejectedValueOnce(new Error('закрепление не удалось'));

    fireEvent.click(screen.getByRole('button', { name: GENERATE_BUTTON }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('закрепление не удалось');
    expect(screen.getByRole('tab', { name: 'Составить список' }).getAttribute('aria-selected')).toBe('true');
    expect(screen.queryByRole('status')).toBeNull();
    expect(container.querySelector('.table-card-head h2').textContent).toBe(PREVIEW_HEADING);
    await waitFor(() =>
      expect(screen.getByRole('button', { name: GENERATE_BUTTON }).disabled).toBe(false)
    );
  });
});

describe('CallListPage: сброс и сохранение предпросмотра «По описанию»', () => {
  it('смена режима на «По фильтрам» сбрасывает предпросмотр; клик по уже активному режиму не сбрасывает', async () => {
    const { container } = await openPromptViaSwitch();
    await submitPrompt();
    expect(container.querySelector('.table-card-head h2').textContent).toBe(PREVIEW_HEADING);

    // клик по активному режиму ничего не сбрасывает и повторного предпросмотра не запускает
    fireEvent.click(screen.getByRole('radio', { name: 'По описанию' }));
    expect(screen.getByText(PREVIEW_HEADING)).not.toBeNull();
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);

    // смена на «По фильтрам» сбрасывает: заглушка предпросмотра вместо списка
    fireEvent.click(screen.getByRole('radio', { name: 'По фильтрам' }));
    expect(screen.queryByText(PREVIEW_HEADING)).toBeNull();
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');
    expect(screen.queryByRole('button', { name: GENERATE_BUTTON })).toBeNull();
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);
  });

  it('переключение вкладок «Составить список» → «Закреплённый список» → назад сохраняет предпросмотр', async () => {
    const { container } = await openPromptViaState();
    await submitPrompt();

    fireEvent.click(screen.getByRole('tab', { name: `Закреплённый список · ${TOTAL}` }));
    expect(screen.queryByText(PREVIEW_HEADING)).toBeNull();

    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    expect(await screen.findByText(PREVIEW_HEADING)).not.toBeNull();
    expect(container.querySelector('.table-card-head h2').textContent).toBe(PREVIEW_HEADING);
    // режим «По описанию» сохранился; предпросмотр страницы — тоже (форма панели при
    // переключении вкладок начинается заново, требование к ней не предъявляется)
    expect(screen.getByRole('radio', { name: 'По описанию' }).getAttribute('aria-checked')).toBe('true');
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);
  });

  it('переключение вкладок туда-обратно сохраняет текст описания, карточку условий и предпросмотр', async () => {
    const { container } = await openPromptViaState();
    await submitPrompt();

    fireEvent.click(screen.getByRole('tab', { name: `Закреплённый список · ${TOTAL}` }));
    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));

    // предпросмотр страницы — тот же, повторного запроса не было
    expect(await screen.findByText(PREVIEW_HEADING)).not.toBeNull();
    expect(container.querySelector('.table-card-head h2').textContent).toBe(PREVIEW_HEADING);
    expect(worklistApi.previewCallList).toHaveBeenCalledTimes(1);

    // текст описания и карточка условий — те же, что до ухода
    expect(screen.getByRole('textbox', { name: 'Кого обзвонить' }).value).toBe(PROMPT);
    expect(screen.getByText('Критерии выборки')).not.toBeNull();
    const chips = Array.from(container.querySelectorAll('.chip.chip-static')).map((c) => c.textContent);
    expect(chips).toEqual(prioritizeCriteriaChips);
  });

  it('после успешного закрепления возврат на «Составить список» показывает пустую форму описания', async () => {
    const { container } = await openPromptViaState();
    await submitPrompt();
    fireEvent.click(screen.getByRole('button', { name: GENERATE_BUTTON }));
    await screen.findByRole('status');

    fireEvent.click(screen.getByRole('tab', { name: 'Составить список' }));
    const textarea = await screen.findByRole('textbox', { name: 'Кого обзвонить' });
    expect(textarea.value).toBe('');
    expect(screen.getByRole('button', { name: 'Подобрать' }).disabled).toBe(true);
    expect(screen.queryByText('Критерии выборки')).toBeNull();
    expect(screen.getByRole('radio', { name: 'По описанию' }).getAttribute('aria-checked')).toBe('true');
    expect(container.querySelector('.table-card-head h2').textContent).toBe('Предпросмотр');
    expect(screen.queryByRole('button', { name: GENERATE_BUTTON })).toBeNull();
  });
});

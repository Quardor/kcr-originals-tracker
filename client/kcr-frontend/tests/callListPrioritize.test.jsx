import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import PrioritizePanel from '@repo/pages/CallListPage/PrioritizePanel.jsx';
import CallListPage from '@repo/pages/CallListPage/CallListPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import {
  prioritizeCriteria,
  prioritizeCriteriaAllEmpty,
  prioritizeCriteriaChips,
  prioritizeCriteriaEmpty,
} from '../tests-local/callListFixtures.js';

// Панель «По описанию» (PrioritizePanel) отдельно от страницы: форма описания → prioritize
// → карточка «Критерии выборки» с чипами; сам список строит общий конвейер предпросмотра
// страницы (onCriteria), поэтому таблицы результатов, экспорта и закрепления в панели нет.
const aiApi = vi.hoisted(() => ({
  prioritize: vi.fn(),
}));
vi.mock('@repo/api/ai', () => aiApi);

// Для тестов пустого предпросмотра на реальной странице (CallListPage): моки те же,
// что у соседних файлов-тестов страницы; панельные тесты эти моки не используют.
const worklistApi = vi.hoisted(() => ({
  fetchCallList: vi.fn(),
  previewCallList: vi.fn(),
  generateCallList: vi.fn(),
  clearCallList: vi.fn(),
}));
vi.mock('@repo/api/worklist', () => worklistApi);

const clientsApi = vi.hoisted(() => ({
  takeClient: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const PROMPT = '  не VIP, непередано больше 25%, ещё не в работе  ';

const PLACEHOLDER = 'Например: не VIP, непередано больше 25% документов, ещё не в работе';
const HINT =
  'Опишите словами, кого нужно обзвонить — помощник превратит описание в условия отбора и покажет всех подходящих клиентов';

function renderPanel() {
  const onCriteria = vi.fn();
  const onReset = vi.fn();
  const view = render(<PrioritizePanel onCriteria={onCriteria} onReset={onReset} />);
  return { onCriteria, onReset, view };
}

async function runPrompt(criteria, { onCriteria, view } = {}) {
  const handles = onCriteria ? { onCriteria, view } : renderPanel();
  aiApi.prioritize.mockResolvedValueOnce({ criteria });
  fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
    target: { value: PROMPT },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));
  await screen.findByText('Критерии выборки');
  return handles;
}

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('PrioritizePanel: форма «Кого обзвонить»', () => {
  it('textarea с placeholder «Например: …», подсказка, кнопка «Подобрать»; выбора «Показать:» нет', () => {
    const { view } = renderPanel();

    const textarea = screen.getByRole('textbox', { name: 'Кого обзвонить' });
    expect(textarea.placeholder).toBe(PLACEHOLDER);
    expect(screen.getByText(HINT)).not.toBeNull();
    expect(screen.getByRole('button', { name: 'Подобрать' })).not.toBeNull();
    // выбор «Показать: 10/20/50» ушёл вместе с готовой выборкой
    expect(screen.queryByRole('combobox', { name: 'Показать:' })).toBeNull();
    expect(view.container.querySelector('select')).toBeNull();
  });

  it('кнопка недоступна при пустом тексте и при тексте из одних пробелов, доступна после ввода', () => {
    const submit = () => screen.getByRole('button', { name: 'Подобрать' });

    renderPanel();
    expect(submit().disabled).toBe(true);

    const textarea = screen.getByRole('textbox', { name: 'Кого обзвонить' });
    fireEvent.change(textarea, { target: { value: '   ' } });
    expect(submit().disabled).toBe(true);
    fireEvent.change(textarea, { target: { value: 'кого обзвонить' } });
    expect(submit().disabled).toBe(false);
  });
});

describe('PrioritizePanel: отправка описания', () => {
  it('prioritize вызван ровно один раз с { prompt: <текст без пробелов по краям> } и без limit', async () => {
    renderPanel();
    aiApi.prioritize.mockResolvedValueOnce({ criteria: prioritizeCriteria });
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));
    await screen.findByText('Критерии выборки');

    expect(aiApi.prioritize).toHaveBeenCalledTimes(1);
    expect(aiApi.prioritize).toHaveBeenCalledWith({ prompt: PROMPT.trim() });
    // ровно одно поле: limit (как и «Показать:») больше не уходит
    expect(Object.keys(aiApi.prioritize.mock.calls[0][0])).toEqual(['prompt']);
  });

  it('пока prioritize не разрешён: «Помощник подбирает условия…», кнопка недоступна', async () => {
    renderPanel();
    aiApi.prioritize.mockImplementationOnce(() => new Promise(() => {}));
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    expect(await screen.findByText('Помощник подбирает условия…')).not.toBeNull();
    expect(screen.getByRole('button', { name: 'Подобрать' }).disabled).toBe(true);
    expect(screen.queryByText('Критерии выборки')).toBeNull();
  });
});

describe('PrioritizePanel: карточка «Критерии выборки»', () => {
  it('чип на каждое условие, включая false; null и пустые массивы чипа не дают', async () => {
    const { onCriteria, view } = await runPrompt(prioritizeCriteria);

    const chips = Array.from(view.container.querySelectorAll('.chip.chip-static')).map(
      (chip) => chip.textContent
    );
    expect(chips).toEqual(prioritizeCriteriaChips);
    expect(chips.join(' ')).toContain('Без долга');
    expect(chips.join(' ')).toContain('Не в работе');
    expect(chips.join(' ')).toContain('Контакт не просрочен');
    // null-критерий (assigned) и пустых массивов в чипах нет
    expect(chips.join(' ')).not.toContain('ответственн');

    // дальше по конвейеру уходит ровно объект criteria
    expect(onCriteria).toHaveBeenCalledTimes(1);
    expect(onCriteria.mock.calls[0][0]).toEqual(prioritizeCriteria);
    expect(Object.keys(onCriteria.mock.calls[0][0]).sort()).toEqual(
      Object.keys(prioritizeCriteria).sort()
    );
  });

  it('подписи типов: clientTypes: [TECH_PARTNER] → «Тип клиента: Техпартнёр», excludeClientTypes → «Кроме типа: …», без сырого енама', async () => {
    const { view } = await runPrompt({
      clientTypes: ['TECH_PARTNER'],
      excludeClientTypes: ['VIP', 'NEWCOMER'],
    });

    const chips = Array.from(view.container.querySelectorAll('.chip.chip-static')).map(
      (chip) => chip.textContent
    );
    expect(chips).toEqual(['Тип клиента: Техпартнёр', 'Кроме типа: VIP', 'Кроме типа: Новичок']);
    expect(view.container.textContent).not.toContain('TECH_PARTNER');
    expect(view.container.textContent).not.toContain('NEWCOMER');
  });

  it('правка текста после результата: карточка исчезает, вызван onReset', async () => {
    const { onCriteria, onReset } = await runPrompt(prioritizeCriteria);
    expect(onCriteria).toHaveBeenCalledTimes(1);
    expect(onReset).not.toHaveBeenCalled();

    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: 'другое описание' },
    });
    expect(screen.queryByText('Критерии выборки')).toBeNull();
    expect(onReset).toHaveBeenCalledTimes(1);
    expect(onCriteria).toHaveBeenCalledTimes(1); // повторно критерии не уходят
  });

  it('правка текста, пока prioritize не разрешён: ответ игнорируется — карточки нет, предпросмотр не запускается, спиннер исчез', async () => {
    const { onCriteria } = renderPanel();
    let resolvePrompt;
    aiApi.prioritize.mockImplementationOnce(
      () => new Promise((resolve) => { resolvePrompt = resolve; })
    );
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));
    expect(await screen.findByText('Помощник подбирает условия…')).not.toBeNull();

    // пользователь правит описание, пока запрос летит
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: 'другое описание' },
    });

    resolvePrompt({ criteria: prioritizeCriteria });
    await waitFor(() => expect(screen.queryByText('Помощник подбирает условия…')).toBeNull());
    // устаревший ответ не должен показать условия и не должен запустить предпросмотр
    expect(screen.queryByText('Критерии выборки')).toBeNull();
    expect(onCriteria).not.toHaveBeenCalled();
  });
});

describe('PrioritizePanel: пустые критерии и ошибка', () => {
  it.each([
    ['пустой объект критериев', prioritizeCriteriaEmpty],
    ['объект, где все значения пусты', prioritizeCriteriaAllEmpty],
  ])('%s: подсказка «Описание не дало условий…», карточки нет, предпросмотр не запускается', async (_name, criteria) => {
    const { onCriteria } = renderPanel();
    aiApi.prioritize.mockResolvedValueOnce({ criteria });
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    expect(
      await screen.findByText('Описание не дало условий отбора. Уточните, кого нужно обзвонить.')
    ).not.toBeNull();
    expect(screen.queryByText('Критерии выборки')).toBeNull();
    expect(onCriteria).not.toHaveBeenCalled();
  });

  it('prioritize отклоняется: [role=alert] с текстом ошибки, предпросмотр не запускается', async () => {
    const { onCriteria } = renderPanel();
    aiApi.prioritize.mockRejectedValueOnce({ code: 'AI_SERVICE_UNAVAILABLE' });
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toBe('ИИ-помощник недоступен. Попробуйте позже');
    expect(onCriteria).not.toHaveBeenCalled();
    expect(screen.queryByText('Критерии выборки')).toBeNull();
  });

  it('подсказка «Описание не дало условий…» лежит внутри карточки формы (form.card), а не между карточками', async () => {
    renderPanel();
    aiApi.prioritize.mockResolvedValueOnce({ criteria: prioritizeCriteriaEmpty });
    fireEvent.change(screen.getByRole('textbox', { name: 'Кого обзвонить' }), {
      target: { value: PROMPT },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Подобрать' }));

    const hint = await screen.findByText(
      'Описание не дало условий отбора. Уточните, кого нужно обзвонить.'
    );
    expect(hint.closest('form.card')).not.toBeNull();
    // постоянная подсказка формы — та же карточка, ошибка ([role=alert]) остаётся вне формы
    expect(screen.getByText(HINT).closest('form.card')).not.toBeNull();
  });
});

describe('PrioritizePanel: в панели нет таблицы результата, закрепления и экспорта', () => {
  it('после подбора: ни таблицы с баллами, ни «Экспорт в xlsx», ни кнопки закрепления панели', async () => {
    const { view } = await runPrompt(prioritizeCriteria);

    expect(view.container.querySelector('table')).toBeNull();
    expect(view.container.querySelector('.prioritize-table')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Экспорт в xlsx' })).toBeNull();
    expect(view.container.textContent).not.toContain('Балл');
    expect(view.container.textContent).not.toContain('Обоснование');
    // на странице закрепление делает общий блок предпросмотра — панель onPin не принимает
    expect(view.container.querySelectorAll('button')).toHaveLength(1); // только «Подобрать»
  });
});

describe('CallListPage: пустой предпросмотр в режиме «По описанию»', () => {
  const ADMIN_TOKEN = (() => {
    const payload = btoa(JSON.stringify({ sub: '1', preferred_username: 'admin', roles: 'ADMIN' }))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '');
    return `header.${payload}.signature`;
  })();

  const PROMPT_EMPTY_TEXT = 'Опишите, кого нужно обзвонить, и нажмите «Подобрать».';
  const FILTERS_EMPTY_TEXT = 'Настройте критерии отбора и нажмите «Предпросмотр списка».';

  function renderPage() {
    return render(
      <AuthProvider>
        <MemoryRouter
          initialEntries={[{ pathname: '/call-list', state: { tab: 'compose', mode: 'prompt' } }]}
        >
          <CallListPage />
        </MemoryRouter>
      </AuthProvider>
    );
  }

  beforeEach(() => {
    localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
    worklistApi.fetchCallList.mockResolvedValue({ totalClients: 0, clients: [] });
  });

  afterEach(() => {
    localStorage.clear();
  });

  it('до подбора таблица предпросмотра зовёт «Опишите, кого нужно обзвонить…», а не «Предпросмотр списка»', async () => {
    renderPage();
    await screen.findByRole('button', { name: 'Подобрать' });

    expect(screen.getByText(PROMPT_EMPTY_TEXT)).not.toBeNull();
    expect(screen.queryByText(FILTERS_EMPTY_TEXT)).toBeNull();
    // кнопки «Предпросмотр списка» в этом режиме нет
    expect(screen.queryByRole('button', { name: 'Предпросмотр списка' })).toBeNull();
    expect(worklistApi.previewCallList).not.toHaveBeenCalled();
  });

  it('в режиме «По фильтрам» пустой предпросмотр — прежний текст «Настройте критерии отбора…»', async () => {
    renderPage();
    fireEvent.click(await screen.findByRole('radio', { name: 'По фильтрам' }));

    expect(await screen.findByText(FILTERS_EMPTY_TEXT)).not.toBeNull();
    expect(screen.queryByText(PROMPT_EMPTY_TEXT)).toBeNull();
    expect(screen.getByRole('button', { name: 'Предпросмотр списка' })).not.toBeNull();
  });
});

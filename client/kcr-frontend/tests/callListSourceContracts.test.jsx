import { existsSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { describe, expect, it } from 'vitest';

// Контракты исходников редизайна /call-list: читаем файлы локального src без рендеринга.
const SRC = resolve(import.meta.dirname, '../src');

const read = (...parts) => readFileSync(join(SRC, ...parts), 'utf8');

describe('Редизайн /call-list: маршрутизация и навигация', () => {
  it('Layout.jsx: ссылки на /ai/prioritize больше нет, пункт навигации «Список на обзвон» ведёт на /call-list', () => {
    const layout = read('components', 'Layout', 'Layout.jsx');
    expect(layout).not.toContain('/ai/prioritize');
    expect(layout).toContain('to="/call-list"');
    expect(layout).toContain('Список на обзвон');
    expect(layout).not.toContain('Подбор клиентов');
  });

  it('Layout.jsx: «Администрирование» и «Импорт» — пункты выпадающего меню на блоке аккаунта, а не бара навигации', () => {
    const layout = read('components', 'Layout', 'Layout.jsx');
    expect(layout).toContain('header-menu');
    expect(layout).toContain('to="/admin"');
    expect(layout).toContain('to="/import"');
    const navMatch = layout.match(/<nav[\s\S]*?<\/nav>/);
    expect(navMatch).not.toBeNull();
    expect(navMatch[0]).not.toContain('/admin');
    expect(navMatch[0]).not.toContain('/import');
  });

  it('App.jsx: маршрут ai/prioritize — редирект на /call-list с state { tab: compose, mode: prompt }, AiPrioritizePage нет', () => {
    const app = read('App.jsx');
    expect(app).toContain('path="ai/prioritize"');
    expect(app).toContain('to="/call-list"');
    expect(app).toContain("state={{ tab: 'compose', mode: 'prompt' }}");
    expect(app).not.toContain('AiPrioritizePage');
  });

  it('pages/AiPrioritizePage удалена', () => {
    expect(existsSync(join(SRC, 'pages', 'AiPrioritizePage'))).toBe(false);
  });

  it('CallListPage.jsx: пункта вкладки «Приоритизация» больше нет', () => {
    const page = read('pages', 'CallListPage', 'CallListPage.jsx');
    expect(page).not.toContain('Приоритизация');
  });
});

describe('Конвейер «По описанию»: контракт исходников', () => {
  it('api/clients.js: fetchClientIdsByKcrCodes больше нет (закрепление через выборку кодов ушло)', () => {
    const clients = read('api', 'clients.js');
    expect(clients).not.toContain('fetchClientIdsByKcrCodes');
  });

  it('CallListPage.jsx: нет fetchClientIdsByKcrCodes и handlePinPrioritized', () => {
    const page = read('pages', 'CallListPage', 'CallListPage.jsx');
    expect(page).not.toContain('fetchClientIdsByKcrCodes');
    expect(page).not.toContain('handlePinPrioritized');
  });

  it('PrioritizePanel.jsx: не импортирует exportXlsx, useSortedRows, SortableTh (таблицы результата и экспорта в панели нет)', () => {
    const panel = read('pages', 'CallListPage', 'PrioritizePanel.jsx');
    expect(panel).not.toContain('exportXlsx');
    expect(panel).not.toContain('useSortedRows');
    expect(panel).not.toContain('SortableTh');
  });

  it('CallListPage.jsx: ровно одно вхождение «Предпросмотр · » и «Составить список (» (общий блок для обоих режимов)', () => {
    const page = read('pages', 'CallListPage', 'CallListPage.jsx');
    expect((page.match(/Предпросмотр · /g) ?? []).length).toBe(1);
    expect((page.match(/Составить список \(/g) ?? []).length).toBe(1);
  });

  it('api/ai.js: prioritize отправляет POST на /ai/prioritize', () => {
    const ai = read('api', 'ai.js');
    const start = ai.indexOf('export function prioritize');
    expect(start).toBeGreaterThanOrEqual(0);
    const body = ai.slice(start, ai.indexOf('export function', start + 10));
    expect(body).toContain('${AI_PATH}/prioritize');
    expect(body).toContain("method: 'POST'");
  });
});

describe('Редизайн /call-list: общие примитивы', () => {
  it('components/ui: SortableTh, SegmentBar, SearchField, FiltersToggle, SelectField существуют', () => {
    for (const name of ['SortableTh', 'SegmentBar', 'SearchField', 'FiltersToggle', 'SelectField']) {
      expect(existsSync(join(SRC, 'components', 'ui', `${name}.jsx`))).toBe(true);
    }
  });

  it('styles/ui/filters.css: .filters, .filters-bar, .filters-actions, .search-field, .filters-toggle, .filters-count, .filters-panel', () => {
    const css = read('styles', 'ui', 'filters.css');
    for (const selector of ['.filters', '.filters-bar', '.filters-actions', '.search-field', '.filters-toggle', '.filters-count', '.filters-panel']) {
      expect(css).toContain(selector);
    }
  });

  it('styles/ui/stats.css: .stats-band, .stat-primary, .segment-bar; tables.css: .sort-arrow; Pagination.css: .table-card-head', () => {
    expect(read('styles', 'ui', 'stats.css')).toContain('.stats-band');
    expect(read('styles', 'ui', 'stats.css')).toContain('.stat-primary');
    expect(read('styles', 'ui', 'stats.css')).toContain('.segment-bar');
    expect(read('styles', 'ui', 'tables.css')).toContain('.sort-arrow');
    expect(read('components', 'Pagination', 'Pagination.css')).toContain('.table-card-head');
  });
});

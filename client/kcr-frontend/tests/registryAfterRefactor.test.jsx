import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import ClientsFilters from '@repo/pages/ClientsPage/ClientsFilters.jsx';
import ClientsStats from '@repo/pages/ClientsPage/ClientsStats.jsx';
import { registryClients } from '../fixtures/clients.js';

vi.mock('@repo/api/clients', () => ({ fetchClients: vi.fn() }));

const VALUES = {
  search: '',
  clientTypes: [],
  kcrActive: '',
  kcrBlocked: '',
  flag: '',
  stage: '',
  sortBy: 'id',
  sortDir: 'asc',
};

function renderFilters(values = VALUES) {
  return render(
    <MemoryRouter initialEntries={['/clients']}>
      <ClientsFilters values={values} onChange={() => {}} onSearch={() => {}} />
    </MemoryRouter>
  );
}

function renderStats() {
  return render(
    <MemoryRouter initialEntries={['/clients']}>
      <ClientsStats stats={{ total: registryClients.length, free: 2, today: 3 }} />
    </MemoryRouter>
  );
}

afterEach(() => {
  cleanup();
});

describe('Реестр после рефакторинга: ClientsFilters на общих примитивах', () => {
  it('строка поиска (type=search) и кнопка «Фильтры»; панель скрыта, пока не нажат toggle', () => {
    const { container } = renderFilters();
    const search = screen.getByRole('searchbox', { name: 'Поиск по коду KCR или ИНН' });
    expect(search.getAttribute('type')).toBe('search');

    const toggle = screen.getByRole('button', { name: 'Фильтры' });
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    expect(container.querySelector('.filters')).not.toBeNull();
    expect(container.querySelector('.filters-bar')).not.toBeNull();
    expect(container.querySelector('.filters-panel')).toBeNull();
    expect(screen.queryByRole('group', { name: 'Тип клиента' })).toBeNull();
    expect(container.querySelector('.clients-filters')).toBeNull();
  });

  it('после клика по «Фильтры» панель открыта (aria-expanded=true) и показывает «Тип клиента» (мультивыбор)', () => {
    renderFilters();
    fireEvent.click(screen.getByRole('button', { name: 'Фильтры' }));
    expect(screen.getByRole('button', { name: 'Фильтры' }).getAttribute('aria-expanded')).toBe('true');
    const typesGroup = screen.getByRole('group', { name: 'Тип клиента' });
    expect(typesGroup.querySelectorAll('input[type=checkbox]')).toHaveLength(4);
    expect(screen.getByRole('checkbox', { name: 'Новичок' })).not.toBeNull();
    expect(screen.getByRole('combobox', { name: 'KCR действует' })).not.toBeNull();
    expect(screen.getByRole('combobox', { name: 'Этап работы' })).not.toBeNull();
  });

  it('классы переименованы на общие: .filters / .filters-bar / .filters-panel, старых .clients-filters* нет', () => {
    const { container } = renderFilters();
    fireEvent.click(screen.getByRole('button', { name: 'Фильтры' }));
    expect(container.querySelector('.filters-panel')).not.toBeNull();
    expect(container.innerHTML).not.toContain('clients-filters');
  });
});

describe('Реестр после рефакторинга: ClientsStats на section.stats-band', () => {
  it('section.stats-band «Сводка по реестру»: три блока — в работе, свободные, контакты сегодня', () => {
    const { container } = renderStats();
    const band = container.querySelector('section.stats-band');
    expect(band).not.toBeNull();
    expect(band.getAttribute('aria-label')).toBe('Сводка по реестру');
    expect(container.querySelector('.clients-stats')).toBeNull();

    const labels = Array.from(band.querySelectorAll('.stat-label')).map((el) => el.textContent);
    expect(labels).toEqual(['В работе у операторов', 'Свободные клиенты', 'Контакты сегодня']);

    const values = Array.from(band.querySelectorAll('.stat-value')).map((el) => el.textContent);
    expect(values).toEqual(['4', '2', '3']); // 6 - 2 = 4 в работе
    expect(band.querySelector('.stat-percent').textContent).toBe('67%');
    expect(band.querySelector('.stat-note').textContent).toBe('33% клиентов в реестре');
    expect(band.querySelectorAll('.segment-bar span.is-filled').length).toBeGreaterThan(0);
  });

  it('без stats — заглушка .stats-band-placeholder без данных', () => {
    const { container } = render(
      <MemoryRouter initialEntries={['/clients']}>
        <ClientsStats stats={null} />
      </MemoryRouter>
    );
    expect(container.querySelector('.stats-band.stats-band-placeholder')).not.toBeNull();
    expect(container.querySelector('.stat-value')).toBeNull();
  });
});

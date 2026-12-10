import { afterEach, describe, expect, it } from 'vitest';
import { cleanup, render, screen } from '@testing-library/react';
import { ClientTypeBadges, displayedClientTypes } from '@repo/components/ui/Badges.jsx';

// Отображаемые типы = ручные clientTypes ∪ авто-«Новичок» (isNewcomer), без дублей.
afterEach(cleanup);

describe('displayedClientTypes: объединение ручных типов с авто-Новичком', () => {
  it('clientTypes без isNewcomer — как есть', () => {
    expect(displayedClientTypes({ clientTypes: ['VIP', 'TECH_PARTNER'], isNewcomer: false }))
      .toEqual(['VIP', 'TECH_PARTNER']);
    expect(displayedClientTypes({ clientTypes: ['VIP'] })).toEqual(['VIP']);
  });

  it('isNewcomer=true добавляет NEWCOMER; дубля с ручным NEWCOMER нет', () => {
    expect(displayedClientTypes({ clientTypes: [], isNewcomer: true })).toEqual(['NEWCOMER']);
    expect(displayedClientTypes({ clientTypes: ['NEWCOMER'], isNewcomer: true })).toEqual(['NEWCOMER']);
    expect(displayedClientTypes({ clientTypes: ['VIP', 'NEWCOMER'], isNewcomer: true }))
      .toEqual(['VIP', 'NEWCOMER']);
  });

  it('пустой набор и отсутствующий клиент — пустой массив', () => {
    expect(displayedClientTypes({ clientTypes: [], isNewcomer: false })).toEqual([]);
    expect(displayedClientTypes(null)).toEqual([]);
    expect(displayedClientTypes({})).toEqual([]);
  });
});

describe('ClientTypeBadges: набор отображаемых типов одной строкой бейджей', () => {
  it('по бейджу на тип с русскими подписями, без дублей', () => {
    const { container } = render(<ClientTypeBadges types={['VIP', 'NEWCOMER', 'NEWCOMER']} />);
    const badges = container.querySelectorAll('.badge-list > .badge');
    expect(badges).toHaveLength(2); // дубль отфильтрован источником набора
    expect(Array.from(badges).map((b) => b.textContent)).toEqual(['VIP', 'Новичок']);
  });

  it('классы бейджей сохранены (badge-type-vip, badge-type-newcomer)', () => {
    const { container } = render(<ClientTypeBadges types={['VIP', 'NEWCOMER']} />);
    expect(container.querySelector('.badge-type-vip')).not.toBeNull();
    expect(container.querySelector('.badge-type-newcomer')).not.toBeNull();
  });

  it('пустой набор — прочерк', () => {
    render(<ClientTypeBadges types={[]} />);
    expect(screen.getByText('—')).not.toBeNull();
  });

  it('карточка клиента (DetailsTab) рисует объединение: авто-Новичок виден и без ручного типа', async () => {
    const DetailsTab = (await import('@repo/pages/ClientCardPage/DetailsTab.jsx')).default;
    const client = {
      kcrCode: 'ABC00005',
      inn: '7707083893',
      kpp: null,
      organizationName: 'ООО Ромашка',
      internalId: null,
      clientTypes: ['VIP'],
      isNewcomer: true,
      workStartDate: '2026-06-15',
      kcrActive: true,
      kcrBlocked: false,
      tariff: null,
      ekbTravelTime: null,
      manager: null,
      flags: [],
      contactPerson: null,
      contactPhone: null,
      contactEmail: null,
      createdAt: '2025-06-01T00:00:00Z',
    };
    const { container } = render(<DetailsTab client={client} />);
    const typeBadges = Array.from(container.querySelectorAll('.badge')).map((b) => b.textContent);
    expect(typeBadges).toContain('VIP');
    expect(typeBadges).toContain('Новичок');
    expect(typeBadges.filter((t) => t === 'Новичок')).toHaveLength(1);
    // дата начала работы показана в реквизитах
    expect(container.textContent).toContain('Дата начала работы');
  });
});

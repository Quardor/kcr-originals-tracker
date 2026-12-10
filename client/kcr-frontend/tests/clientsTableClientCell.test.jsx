import { readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import ClientsTable from '@repo/pages/ClientsPage/ClientsTable.jsx';
import { registryClients } from '../fixtures/clients.js';

vi.mock('@repo/api/clients', () => ({ fetchClients: vi.fn() }));

const SRC = resolve(import.meta.dirname, '../src');

function renderTable() {
  return render(
    <MemoryRouter initialEntries={['/clients']}>
      <ClientsTable clients={registryClients} sortBy="organizationName" sortDir="asc" onSort={() => {}} />
    </MemoryRouter>
  );
}

afterEach(() => {
  cleanup();
});

describe('ClientsTable: структура первой ячейки', () => {
  it('в каждой строке td > div.cell-stack > a.client-name + span.cell-code, без a.cell-link', () => {
    const { container } = renderTable();
    const ths = container.querySelectorAll('thead th');
    expect(ths).toHaveLength(6);
    expect(ths[0].textContent.replace(/[↑↓]/g, '').trim()).toBe('Клиент / ИНН');
    const rows = container.querySelectorAll('tbody tr');
    expect(rows).toHaveLength(registryClients.length);
    registryClients.forEach((client, i) => {
      const tr = rows[i];
      const first = tr.querySelector('td');
      const stack = first.querySelector(':scope > div.cell-stack');
      expect(stack).not.toBeNull();
      expect(stack.children).toHaveLength(2);
      const link = stack.querySelector(':scope > a.client-name');
      expect(link).not.toBeNull();
      expect(link.getAttribute('href')).toBe(`/clients/${client.id}`);
      expect(link.textContent).toBe(client.organizationName ?? client.kcrCode);
      const code = stack.querySelector(':scope > span.cell-code');
      expect(code).not.toBeNull();
      expect(code.textContent).toBe(`${client.kcrCode} · ${client.inn}`);
      expect(tr.querySelector('a.cell-link')).toBeNull();
      const innCells = Array.from(tr.querySelectorAll('td')).filter(
        (td) => td.textContent.trim() === client.inn
      );
      expect(innCells).toHaveLength(0);
    });
  });

  it('при organizationName === null текст ссылки = kcrCode', () => {
    const { container } = renderTable();
    const nullClient = registryClients.find((client) => client.organizationName === null);
    const row = Array.from(container.querySelectorAll('tbody tr')).find((tr) =>
      tr.querySelector('span.cell-code')?.textContent.startsWith(nullClient.kcrCode)
    );
    expect(row).not.toBeUndefined();
    expect(row.querySelector('a.client-name').textContent).toBe(nullClient.kcrCode);
  });
});

describe('ClientsTable: CSS-контракт', () => {
  it('styles/ui/tables.css: .client-name (font-weight: 700) и .client-name:hover (underline)', () => {
    const css = readFileSync(join(SRC, 'styles', 'ui', 'tables.css'), 'utf8');
    const base = css.match(/(^|\n)\.client-name\s*\{[^}]*\}/);
    expect(base).not.toBeNull();
    expect(base[0]).toContain('font-weight: 700');
    const hover = css.match(/\.client-name:hover\s*\{[^}]*\}/);
    expect(hover).not.toBeNull();
    expect(hover[0]).toContain('text-decoration: underline');
  });

  it('pages/ClientsPage/ClientsTable.css: базового правила .client-name нет, есть .clients-row:hover .client-name с underline', () => {
    const css = readFileSync(join(SRC, 'pages', 'ClientsPage', 'ClientsTable.css'), 'utf8');
    expect(css.match(/(^|\n)\.client-name\s*\{/)).toBeNull();
    const hover = css.match(/\.clients-row:hover \.client-name\s*\{[^}]*\}/);
    expect(hover).not.toBeNull();
    expect(hover[0]).toContain('underline');
  });
});

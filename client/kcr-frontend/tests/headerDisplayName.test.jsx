import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import Layout from '@repo/components/Layout/Layout.jsx';

vi.mock('@repo/api/auth', () => ({
  login: vi.fn(),
  logout: vi.fn().mockResolvedValue(undefined),
}));

function makeToken(claims) {
  const json = JSON.stringify(claims);
  const latin = encodeURIComponent(json).replace(/%([0-9A-F]{2})/g, (_, hex) => String.fromCharCode(parseInt(hex, 16)));
  const payload = btoa(latin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  return `header.${payload}.signature`;
}

afterEach(() => {
  cleanup();
  localStorage.clear();
});

function renderLayout() {
  return render(
    <MemoryRouter initialEntries={['/clients']}>
      <AuthProvider>
        <Routes>
          <Route element={<Layout />}>
            <Route path="*" element={<main>Контент страницы</main>} />
          </Route>
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  );
}

describe('Layout: шапка и навигация', () => {
  it('показывает displayName и инициалы из него, меню «Администрирование/Импорт» на блоке аккаунта только у админа', () => {
    localStorage.setItem(
      'kcr.accessToken',
      makeToken({ sub: '1', preferred_username: 'admin', display_name: 'Мария Петрова', roles: 'ADMIN' })
    );
    const { container } = renderLayout();

    const name = container.querySelector('.header-user-name');
    expect(name.textContent).toBe('Мария Петрова');
    const avatar = container.querySelector('.avatar');
    expect(avatar.textContent).toBe('МП');
    expect(container.querySelector('.header-user-role').textContent).toBe('Администратор');

    // В баре навигации пунктов «Администрирование» и «Импорт» больше нет...
    const navLinks = Array.from(container.querySelectorAll('.nav a'));
    expect(navLinks.find((a) => a.textContent.includes('Администрирование'))).toBeUndefined();
    expect(navLinks.find((a) => a.textContent.includes('Импорт'))).toBeUndefined();
    // ...а блок аккаунта — триггер выпадающего меню, изначально закрытый.
    const userBlock = container.querySelector('.header-user');
    expect(userBlock).not.toBeNull();
    expect(userBlock.getAttribute('aria-haspopup')).toBe('true');
    expect(userBlock.getAttribute('aria-expanded')).toBe('false');
    expect(container.querySelector('.header-menu')).toBeNull();

    // Наведение на блок аккаунта открывает меню с прежними маршрутами...
    fireEvent.mouseOver(userBlock);
    expect(userBlock.getAttribute('aria-expanded')).toBe('true');
    const menu = container.querySelector('.header-menu');
    expect(menu).not.toBeNull();
    const adminLink = Array.from(menu.querySelectorAll('a')).find((a) => a.textContent.includes('Администрирование'));
    expect(adminLink).toBeDefined();
    expect(adminLink.getAttribute('href')).toBe('/admin');
    const importLink = Array.from(menu.querySelectorAll('a')).find((a) => a.textContent.includes('Импорт'));
    expect(importLink).toBeDefined();
    expect(importLink.getAttribute('href')).toBe('/import');

    // ...уход с блока закрывает его.
    fireEvent.mouseOut(userBlock);
    expect(container.querySelector('.header-menu')).toBeNull();

    // Клик по блоку аккаунта переключает меню (фолбэк для тача).
    fireEvent.click(userBlock);
    expect(container.querySelector('.header-menu')).not.toBeNull();
    fireEvent.click(userBlock);
    expect(container.querySelector('.header-menu')).toBeNull();

    // Клик вне блока аккаунта закрывает открытое меню.
    fireEvent.click(userBlock);
    expect(container.querySelector('.header-menu')).not.toBeNull();
    fireEvent.mouseDown(document.body);
    expect(container.querySelector('.header-menu')).toBeNull();

    // Клик по «Выйти» меню не открывает.
    fireEvent.click(container.querySelector('.header-logout'));
    expect(container.querySelector('.header-menu')).toBeNull();
  });

  it('у оператора — displayName из fallback, меню «Администрирование/Импорт» нет и по наведению не появляется', () => {
    localStorage.setItem(
      'kcr.accessToken',
      makeToken({ sub: '2', preferred_username: 'opetrova', roles: 'OPERATOR' })
    );
    const { container } = renderLayout();

    expect(container.querySelector('.header-user-name').textContent).toBe('opetrova');
    expect(container.querySelector('.avatar').textContent).toBe('OP');
    expect(container.querySelector('.header-user-role').textContent).toBe('Оператор');
    expect(container.querySelector('a[href="/admin"]')).toBeNull();
    expect(container.querySelector('a[href="/import"]')).toBeNull();

    const userBlock = container.querySelector('.header-user');
    expect(userBlock.getAttribute('aria-haspopup')).toBeNull();
    fireEvent.mouseOver(userBlock);
    expect(container.querySelector('.header-menu')).toBeNull();

    expect(container.querySelector('.header-logout')).not.toBeNull();
  });

  it('в баре навигации пункт «Список на обзвон» ведёт на /call-list, «Подбор клиентов» больше нет', () => {
    localStorage.setItem(
      'kcr.accessToken',
      makeToken({ sub: '1', preferred_username: 'admin', display_name: 'Мария Петрова', roles: 'ADMIN' })
    );
    const { container } = renderLayout();

    const callListLink = Array.from(container.querySelectorAll('.nav a')).find((a) =>
      a.textContent.includes('Список на обзвон')
    );
    expect(callListLink).toBeDefined();
    expect(callListLink.getAttribute('href')).toBe('/call-list');
    expect(container.textContent).not.toContain('Подбор клиентов');
  });

  it('content pages рендерятся через Outlet', () => {
    localStorage.setItem(
      'kcr.accessToken',
      makeToken({ sub: '1', preferred_username: 'admin', display_name: 'Мария Петрова', roles: 'ADMIN' })
    );
    const { container } = renderLayout();
    expect(container.textContent).toContain('Контент страницы');
  });
});

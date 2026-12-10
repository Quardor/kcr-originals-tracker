import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render } from '@testing-library/react';
import { AuthProvider, useAuth } from '@repo/auth/AuthContext.jsx';
import { decodeUser } from '@repo/auth/jwt.js';

vi.mock('@repo/api/auth', () => ({
  login: vi.fn(),
  logout: vi.fn().mockResolvedValue(undefined),
}));

/** base64url JWT-подобного токена: header.payload.signature. */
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

describe('jwt.decodeUser: claim display_name', () => {
  it('читает display_name нового токена', () => {
    const token = makeToken({ sub: '7', preferred_username: 'opetrova', display_name: 'Ольга Петрова', roles: 'OPERATOR' });
    const user = decodeUser(token);
    expect(user.displayName).toBe('Ольга Петрова');
    expect(user.username).toBe('opetrova');
    expect(user.id).toBe(7);
  });

  it('без display_name (старый токен) — fallback на preferred_username', () => {
    const token = makeToken({ sub: '2', preferred_username: 'opetrova', roles: 'OPERATOR' });
    const user = decodeUser(token);
    expect(user.displayName).toBe('opetrova');
  });

  it('без обоих claims displayName — пустая строка', () => {
    const token = makeToken({ sub: '1', roles: 'ADMIN' });
    expect(decodeUser(token).displayName).toBe('');
  });
});

describe('AuthContext: displayName пользователя', () => {
  function Probe() {
    const { user, isAdmin, register } = useAuth();
    return (
      <div>
        <span data-testid="display">{user?.displayName ?? 'none'}</span>
        <span data-testid="username">{user?.username ?? 'none'}</span>
        <span data-testid="admin">{String(isAdmin)}</span>
        <span data-testid="has-register">{String(typeof register === 'function')}</span>
      </div>
    );
  }

  it('берёт displayName из claim display_name при инициализации сессии', () => {
    localStorage.setItem('kcr.accessToken', makeToken({ sub: '1', preferred_username: 'admin', display_name: 'Мария Петрова', roles: 'ADMIN' }));
    const { getByTestId } = render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    expect(getByTestId('display').textContent).toBe('Мария Петрова');
    expect(getByTestId('username').textContent).toBe('admin');
    expect(getByTestId('admin').textContent).toBe('true');
  });

  it('старый токен без display_name — fallback на preferred_username', () => {
    localStorage.setItem('kcr.accessToken', makeToken({ sub: '2', preferred_username: 'opetrova', roles: 'OPERATOR' }));
    const { getByTestId } = render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    expect(getByTestId('display').textContent).toBe('opetrova');
    expect(getByTestId('admin').textContent).toBe('false');
  });

  it('register больше нет в контексте (регистрация удалена)', () => {
    const { getByTestId } = render(
      <AuthProvider>
        <Probe />
      </AuthProvider>
    );
    expect(getByTestId('has-register').textContent).toBe('false');
  });
});

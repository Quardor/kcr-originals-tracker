import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';
import LoginPage from '@repo/pages/LoginPage/LoginPage.jsx';

const loginMock = vi.fn().mockResolvedValue({ accessToken: 'fake.token', refreshToken: 'fake.refresh' });

vi.mock('@repo/api/auth', () => ({
  login: (...args) => loginMock(...args),
  logout: vi.fn().mockResolvedValue(undefined),
}));

afterEach(() => {
  cleanup();
  localStorage.clear();
  loginMock.mockClear();
});

function renderLogin() {
  return render(
    <MemoryRouter initialEntries={['/login']}>
      <AuthProvider>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/clients" element={<div>Реестр клиентов</div>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>
  );
}

describe('LoginPage: регистрация удалена', () => {
  it('на странице нет вкладки и кнопки «Регистрация», только вход', () => {
    const { container } = renderLogin();
    expect(container.querySelectorAll('.login-tabs')).toHaveLength(0);
    expect(container.textContent).not.toContain('Регистрация создаёт');
    const submit = container.querySelector('button[type="submit"]');
    expect(submit).not.toBeNull();
    expect(submit.textContent).toBe('Войти');
    // Поле email из регистрации удалено — остались только логин и пароль.
    expect(container.querySelectorAll('input')).toHaveLength(2);
    expect(container.querySelector('input[type="email"]')).toBeNull();
  });

  it('показывает подсказку, что аккаунты выдаёт администратор', () => {
    const { container } = renderLogin();
    const note = container.querySelector('.login-note');
    expect(note).not.toBeNull();
    expect(note.textContent).toContain('Регистрация закрыта — аккаунты выдаёт администратор');
  });

  it('вход отправляет login(username, password) и уводит на /clients', async () => {
    const { container, getByText } = renderLogin();
    const [usernameInput, passwordInput] = container.querySelectorAll('input');
    fireEvent.change(usernameInput, { target: { value: '  opetrova  ' } });
    fireEvent.change(passwordInput, { target: { value: 'secret123' } });
    fireEvent.click(container.querySelector('button[type="submit"]'));

    await waitFor(() => {
      expect(loginMock).toHaveBeenCalledWith('opetrova', 'secret123');
      expect(loginMock).toHaveBeenCalledTimes(1);
    });
    await waitFor(() => {
      expect(getByText('Реестр клиентов')).not.toBeNull();
    });
  });
});

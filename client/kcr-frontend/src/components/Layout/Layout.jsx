import { useEffect, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { initials, roleLabel } from '../../utils/format';
import BrandMark from '../BrandMark/BrandMark';
import './Layout.css';

// Родительский элемент вложенных роутов: содержимое страниц приходит через <Outlet />,
// а не через children — иначе все вложенные страницы рендерятся пустыми.
export default function Layout() {
  const { user, isAdmin, logout } = useAuth();
  const navigate = useNavigate();
  const [menuOpen, setMenuOpen] = useState(false);
  const userBlockRef = useRef(null);

  // stopPropagation, чтобы клик по «Выйти» не переключал выпадающее меню аккаунта.
  const handleLogout = async (event) => {
    event.stopPropagation();
    await logout();
    navigate('/login');
  };

  // Клик вне блока аккаунта закрывает меню (Escape — тоже).
  useEffect(() => {
    if (!menuOpen) return undefined;
    const handlePointerDown = (event) => {
      if (userBlockRef.current && !userBlockRef.current.contains(event.target)) {
        setMenuOpen(false);
      }
    };
    const handleKeyDown = (event) => {
      if (event.key === 'Escape') setMenuOpen(false);
    };
    document.addEventListener('mousedown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [menuOpen]);

  const menuVisible = isAdmin && menuOpen;
  // Наведение/клик работают только когда есть что показывать (роль — админ).
  const userBlockProps = isAdmin
    ? {
        ref: userBlockRef,
        onMouseEnter: () => setMenuOpen(true),
        onMouseLeave: () => setMenuOpen(false),
        onClick: () => setMenuOpen((open) => !open),
      }
    : { ref: userBlockRef };

  return (
    <div className="app">
      <header className="app-header">
        <div className="app-header-inner">
          <Link to="/clients" className="brand" aria-label="Оригиналы КЦР — на главную">
            <BrandMark />
            <span className="brand-name">Оригиналы</span>
            <span className="brand-tag">КЦР</span>
          </Link>

          <nav className="nav" aria-label="Основная навигация">
            <NavLink to="/clients">Реестр</NavLink>
            <NavLink to="/today">Сегодня</NavLink>
            <NavLink to="/call-list">Список на обзвон</NavLink>
            <NavLink to="/ai/analytics">Аналитика</NavLink>
            <NavLink to="/ai" end>Помощник</NavLink>
          </nav>

          {/* Блок аккаунта — триггер выпадающего меню «Администрирование / Импорт» (только у админа):
              открытие по наведению, клик — фолбэк для тача, клик мимо — закрытие. */}
          <div
            className={`header-user${isAdmin ? ' has-menu' : ''}`}
            aria-haspopup={isAdmin || undefined}
            aria-expanded={isAdmin ? menuOpen : undefined}
            {...userBlockProps}
          >
            <span className="avatar" aria-hidden="true">{initials(user?.displayName)}</span>
            <div className="header-user-text">
              <span className="header-user-name">{user?.displayName}</span>
              <span className="header-user-role">{roleLabel(user?.role)}</span>
            </div>
            <button type="button" className="header-logout" onClick={handleLogout}>
              Выйти
            </button>
            {menuVisible && (
              <div className="header-menu" role="menu" aria-label="Администрирование и импорт">
                <NavLink role="menuitem" to="/admin">Администрирование</NavLink>
                <NavLink role="menuitem" to="/import">Импорт</NavLink>
              </div>
            )}
          </div>
        </div>
      </header>

      <main className="app-main">
        <Outlet />
      </main>
    </div>
  );
}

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

  const handleLogout = async () => {
    await logout();
    navigate('/login');
  };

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
            {isAdmin && <NavLink to="/import">Импорт</NavLink>}
            <NavLink to="/call-list">Подбор клиентов</NavLink>
            <NavLink to="/letters">Письма</NavLink>
            <NavLink to="/ai/analytics">Аналитика</NavLink>
            <NavLink to="/ai" end>Помощник</NavLink>
            {isAdmin && <NavLink to="/ai/prioritize">Приоритизация</NavLink>}
          </nav>

          <div className="header-user">
            <span className="avatar" aria-hidden="true">{initials(user?.username)}</span>
            <div className="header-user-text">
              <span className="header-user-name">{user?.username}</span>
              <span className="header-user-role">{roleLabel(user?.role)}</span>
            </div>
            <button type="button" className="header-logout" onClick={handleLogout}>
              Выйти
            </button>
          </div>
        </div>
      </header>

      <main className="app-main">
        <Outlet />
      </main>
    </div>
  );
}

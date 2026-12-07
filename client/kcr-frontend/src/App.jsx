import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import { AuthProvider } from './auth/AuthContext';
import Layout from './components/Layout/Layout';
import Protected from './components/Protected/Protected';
import AdminPage from './pages/AdminPage/AdminPage';
import AiAnalyticsPage from './pages/AiAnalyticsPage/AiAnalyticsPage';
import AiChatPage from './pages/AiChatPage/AiChatPage';
import CallListPage from './pages/CallListPage/CallListPage';
import ClientCardPage from './pages/ClientCardPage/ClientCardPage';
import ClientFormPage from './pages/ClientFormPage/ClientFormPage';
import ClientsPage from './pages/ClientsPage/ClientsPage';
import ImportPage from './pages/ImportPage/ImportPage';
import ImportSessionsPage from './pages/ImportSessionsPage/ImportSessionsPage';
import LoginPage from './pages/LoginPage/LoginPage';
import NotFoundPage from './pages/NotFoundPage/NotFoundPage';
import TodayPage from './pages/TodayPage/TodayPage';

export default function App() {
  return (
    <AuthProvider>
      <BrowserRouter>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          {/* Всё, кроме /login, — за аутентификацией; при истечении сессии
              Protected реактивно вернёт сюда. */}
          <Route
            path="/"
            element={
              <Protected>
                <Layout />
              </Protected>
            }
          >
            <Route index element={<Navigate to="/clients" replace />} />
            <Route path="clients" element={<ClientsPage />} />
            <Route path="today" element={<TodayPage />} />
            <Route
              path="admin"
              element={
                <Protected adminOnly>
                  <AdminPage />
                </Protected>
              }
            />
            <Route path="call-list" element={<CallListPage />} />
            <Route path="ai" element={<AiChatPage />} />
            {/* Страница «Приоритизация» переехала во вкладку /call-list; старый адрес — редирект */}
            <Route
              path="ai/prioritize"
              element={
                <Protected adminOnly>
                  <Navigate to="/call-list" replace state={{ tab: 'compose', mode: 'prompt' }} />
                </Protected>
              }
            />
            <Route path="ai/analytics" element={<AiAnalyticsPage />} />
            <Route
              path="clients/new"
              element={
                <Protected adminOnly>
                  <ClientFormPage />
                </Protected>
              }
            />
            <Route path="clients/:id" element={<ClientCardPage />} />
            <Route
              path="clients/:id/edit"
              element={
                <Protected adminOnly>
                  <ClientFormPage />
                </Protected>
              }
            />
            <Route
              path="import"
              element={
                <Protected adminOnly>
                  <ImportPage />
                </Protected>
              }
            />
            <Route
              path="import/sessions"
              element={
                <Protected adminOnly>
                  <ImportSessionsPage />
                </Protected>
              }
            />
            <Route path="*" element={<NotFoundPage />} />
          </Route>
        </Routes>
      </BrowserRouter>
    </AuthProvider>
  );
}

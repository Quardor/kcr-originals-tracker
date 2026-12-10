import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import ClientCardPage from '@repo/pages/ClientCardPage/ClientCardPage.jsx';
import { AuthProvider } from '@repo/auth/AuthContext.jsx';

const emailsApi = vi.hoisted(() => ({
  fetchEmailTemplates: vi.fn(),
  fetchClientEmailDrafts: vi.fn(),
  createEmailDraft: vi.fn(),
  sendEmailDraft: vi.fn(),
}));
vi.mock('@repo/api/emails', () => emailsApi);

const clientsApi = vi.hoisted(() => ({
  fetchClient: vi.fn(),
  fetchClientSnapshots: vi.fn(),
  fetchClients: vi.fn(),
  takeClient: vi.fn(),
  updateAssignment: vi.fn(),
  updateStage: vi.fn(),
}));
vi.mock('@repo/api/clients', () => clientsApi);

const claimsApi = vi.hoisted(() => ({
  fetchUsers: vi.fn(),
  fetchClaims: vi.fn(),
  createClaim: vi.fn(),
  updateClaim: vi.fn(),
  addSanction: vi.fn(),
  updateSanction: vi.fn(),
}));
vi.mock('@repo/api/claims', () => claimsApi);

const eventsApi = vi.hoisted(() => ({
  fetchEvents: vi.fn(),
  createEvent: vi.fn(),
}));
vi.mock('@repo/api/events', () => eventsApi);

function makeToken(sub, role) {
  const payload = btoa(JSON.stringify({ sub: String(sub), preferred_username: 'ivanov', roles: role }))
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/, '');
  return `header.${payload}.signature`;
}

const ADMIN_TOKEN = makeToken(1, 'ADMIN');

const CLIENT = {
  id: 501,
  kcrCode: 'TST00498',
  inn: '3965385842',
  organizationName: 'АНО «АксюмаАльянс»',
  stage: 'FIRST_CALL',
  clientType: 'NEWCOMER',
  assigneeId: 2,
  assigneeUsername: 'opetrova',
  contactPerson: 'Смирнова Анна',
  contactEmail: 'smirnova@axs.ru',
  manager: 'Ковалёва',
  nextContactAt: null,
  kcrActive: true,
  kcrBlocked: false,
};

const EMPTY_PAGE = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

const PENDING_DRAFT = {
  id: 7,
  clientId: 501,
  templateCode: 'CALL_MISSED',
  templateName: 'Если не дозвонились',
  recipientEmail: 'smirnova@axs.ru',
  subject: 'Задолженность по документам, по выпущенным сертификатам АНО «АксюмаАльянс», код КЦР TST00498',
  body: 'Добрый день, Анна!!!\n\nМы ждём документы до 20 декабря 2026 г.',
  status: 'PENDING',
  createdAt: '2026-12-06T10:00:00Z',
  sentAt: null,
};

const SENT_RESPONSE = {
  ...PENDING_DRAFT,
  status: 'SENT',
  sentAt: '2026-12-06T12:30:00Z',
};

const SENT_OLD_DRAFT = {
  id: 5,
  clientId: 501,
  templateCode: 'CALL_SUMMARY',
  templateName: 'Письмо после успешного звонка',
  recipientEmail: 'smirnova@axs.ru',
  subject: 'Итоги звонка',
  body: 'Добрый день, Анна!!!',
  status: 'SENT',
  createdAt: '2026-12-01T09:00:00Z',
  sentAt: '2026-12-01T10:00:00Z',
};

async function renderCard(drafts) {
  localStorage.setItem('kcr.accessToken', ADMIN_TOKEN);
  clientsApi.fetchClient.mockResolvedValue(CLIENT);
  clientsApi.fetchClientSnapshots.mockResolvedValue([]);
  claimsApi.fetchUsers.mockResolvedValue([]);
  eventsApi.fetchEvents.mockResolvedValue(EMPTY_PAGE);
  emailsApi.fetchClientEmailDrafts.mockResolvedValue(drafts);
  render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/clients/501']}>
        <Routes>
          <Route path="/clients/:id" element={<ClientCardPage />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
  await screen.findByRole('link', { name: '← Реестр клиентов' });
}

beforeEach(() => {
  emailsApi.fetchEmailTemplates.mockResolvedValue({
    templates: [
      {
        code: 'CALL_MISSED',
        name: 'Если не дозвонились',
        subject: 'Задолженность по документам, по выпущенным сертификатам {{organizationName}}, код КЦР {{kcrCode}}',
        extras: [],
      },
    ],
  });
  emailsApi.createEmailDraft.mockResolvedValue(PENDING_DRAFT);
  emailsApi.sendEmailDraft.mockResolvedValue(SENT_RESPONSE);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('LetterDraftBlock: ревью PENDING-черновика', () => {
  it('рендерит самый свежий PENDING-черновик: шапка, получатель, тема, тело; SENT-черновики блоком не рендерятся', async () => {
    await renderCard([PENDING_DRAFT, SENT_OLD_DRAFT]);

    expect(screen.getByRole('heading', { name: 'Письмо на отправку' })).not.toBeNull();
    expect(screen.getByText('Если не дозвонились')).not.toBeNull();
    expect(screen.getByText('Получатель: smirnova@axs.ru')).not.toBeNull();
    expect(
      screen.getByText('Задолженность по документам, по выпущенным сертификатам АНО «АксюмаАльянс», код КЦР TST00498')
    ).not.toBeNull();
    const pre = screen.getByText(/Добрый день, Анна!!!/);
    expect(pre.tagName).toBe('PRE');
    expect(pre.className).toBe('letter-draft-body');
    // SENT-черновик от 1 декабря не превращается в блок ревью
    expect(screen.queryByText('Итоги звонка')).toBeNull();
    expect(screen.getByRole('button', { name: 'Подтвердить и отправить' })).not.toBeNull();
    expect(screen.getByRole('button', { name: 'Перегенерировать' })).not.toBeNull();
  });

  it('без PENDING-черновиков блок не показывается', async () => {
    await renderCard([SENT_OLD_DRAFT]);
    expect(screen.queryByRole('heading', { name: 'Письмо на отправку' })).toBeNull();
    expect(emailsApi.sendEmailDraft).not.toHaveBeenCalled();
  });
});

describe('LetterDraftBlock: отправка', () => {
  it('«Подтвердить и отправить» вызывает sendEmailDraft; на время запроса кнопки disabled и виден Spinner', async () => {
    let resolveSend;
    emailsApi.sendEmailDraft.mockImplementationOnce(
      () => new Promise((resolve) => { resolveSend = resolve; })
    );
    await renderCard([PENDING_DRAFT]);

    fireEvent.click(screen.getByRole('button', { name: 'Подтвердить и отправить' }));
    expect(emailsApi.sendEmailDraft).toHaveBeenCalledTimes(1);
    expect(emailsApi.sendEmailDraft).toHaveBeenCalledWith(501, 7);
    await screen.findByRole('status');
    expect(screen.getByRole('button', { name: 'Подтвердить и отправить' }).disabled).toBe(true);
    expect(screen.getByRole('button', { name: 'Перегенерировать' }).disabled).toBe(true);

    resolveSend(SENT_RESPONSE);
    await screen.findByText(/Письмо отправлено/);
    // вместо блока — строка «Письмо отправлено {дата}», drafts перезагружены
    expect(screen.queryByRole('heading', { name: 'Письмо на отправку' })).toBeNull();
    expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledTimes(2);
  });

  it('ошибка отправки: ErrorBox над кнопками с message сервера, блок остаётся', async () => {
    emailsApi.sendEmailDraft.mockRejectedValueOnce({
      code: 'MAIL_NOT_CONFIGURED',
      message: 'SMTP не настроен',
    });
    await renderCard([PENDING_DRAFT]);

    fireEvent.click(screen.getByRole('button', { name: 'Подтвердить и отправить' }));
    await screen.findByRole('alert');
    expect(screen.getByRole('alert').textContent).toBe('SMTP не настроен');
    expect(screen.getByRole('button', { name: 'Подтвердить и отправить' }).disabled).toBe(false);
    expect(screen.getByRole('heading', { name: 'Письмо на отправку' })).not.toBeNull();
  });
});

describe('LetterDraftBlock: перегенерация', () => {
  it('«Перегенерировать» открывает модалку с тем же шаблоном и получателем', async () => {
    await renderCard([PENDING_DRAFT]);
    fireEvent.click(screen.getByRole('button', { name: 'Перегенерировать' }));

    const dialog = await screen.findByRole('dialog', { name: 'Составить письмо' });
    const radio = await screen.findByRole('radio', { name: /Если не дозвонились/ });
    await waitFor(() => expect(radio.checked).toBe(true));
    expect(radio.closest('label').textContent).toContain('АНО «АксюмаАльянс»');
    expect(dialog.querySelector('input[type="email"]').value).toBe('smirnova@axs.ru');
  });
});

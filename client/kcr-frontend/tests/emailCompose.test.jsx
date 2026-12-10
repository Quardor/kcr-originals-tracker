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

// Ответственный оператор — sub 2 (assigneeId), админ — любой sub.
const ADMIN_TOKEN = makeToken(1, 'ADMIN');
const ASSIGNEE_TOKEN = makeToken(2, 'OPERATOR');
const OTHER_OPERATOR_TOKEN = makeToken(3, 'OPERATOR');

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

const TEMPLATES = {
  templates: [
    {
      code: 'CALL_MISSED',
      name: 'Если не дозвонились',
      subject: 'Задолженность по документам, по выпущенным сертификатам {{organizationName}}, код КЦР {{kcrCode}}',
      extras: [],
    },
    {
      code: 'CALL_SUMMARY',
      name: 'Письмо после успешного звонка',
      subject: 'Итоги звонка по вопросу задолженность по документам, {{organizationName}}, код КЦР {{kcrCode}}',
      extras: [{ key: 'deadline', label: 'Срок передачи документов', required: true }],
    },
    {
      code: 'MEETING_AGENDA',
      name: 'Письмо, если клиент запросил адженду',
      subject: 'Повестка встречи «Задолженность по документам, {{organizationName}}, код КЦР {{kcrCode}}»',
      extras: [],
    },
  ],
};

const PENDING_DRAFT = {
  id: 7,
  clientId: 501,
  templateCode: 'CALL_MISSED',
  templateName: 'Если не дозвонились',
  recipientEmail: 'smirnova@axs.ru',
  subject: 'Задолженность по документам АНО «АксюмаАльянс»',
  body: 'Добрый день, Анна!!!',
  status: 'PENDING',
  createdAt: '2026-12-06T10:00:00Z',
  sentAt: null,
};

function renderCard(token) {
  localStorage.setItem('kcr.accessToken', token);
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/clients/501']}>
        <Routes>
          <Route path="/clients/:id" element={<ClientCardPage />} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>
  );
}

async function openCard(token) {
  const view = renderCard(token);
  await screen.findByRole('link', { name: '← Реестр клиентов' });
  return view;
}

async function openComposeModal(token = ADMIN_TOKEN) {
  const view = await openCard(token);
  fireEvent.click(screen.getByRole('button', { name: 'Составить письмо' }));
  await screen.findByRole('dialog', { name: 'Составить письмо' });
  await screen.findByRole('radio', { name: /Если не дозвонились/ });
  return view;
}

beforeEach(() => {
  clientsApi.fetchClient.mockResolvedValue(CLIENT);
  clientsApi.fetchClientSnapshots.mockResolvedValue([]);
  claimsApi.fetchUsers.mockResolvedValue([]);
  claimsApi.fetchClaims.mockResolvedValue(EMPTY_PAGE);
  eventsApi.fetchEvents.mockResolvedValue(EMPTY_PAGE);
  emailsApi.fetchEmailTemplates.mockResolvedValue(TEMPLATES);
  emailsApi.fetchClientEmailDrafts.mockResolvedValue([]);
  emailsApi.createEmailDraft.mockResolvedValue(PENDING_DRAFT);
  emailsApi.sendEmailDraft.mockResolvedValue(PENDING_DRAFT);
});

afterEach(() => {
  cleanup();
  localStorage.clear();
  vi.clearAllMocks();
});

describe('Кнопка «Составить письмо» и права на неё', () => {
  it('видна админу на чужом клиенте; черновики при этом загружаются', async () => {
    await openCard(ADMIN_TOKEN);
    expect(screen.getByRole('button', { name: 'Составить письмо' })).not.toBeNull();
    await waitFor(() => expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledTimes(1));
    expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledWith('501');
  });

  it('видна ответственному оператору (user.id === client.assigneeId)', async () => {
    await openCard(ASSIGNEE_TOKEN);
    expect(screen.getByRole('button', { name: 'Составить письмо' })).not.toBeNull();
    await waitFor(() => expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledTimes(1));
  });

  it('скрыта у прочих операторов; черновики не запрашиваются', async () => {
    await openCard(OTHER_OPERATOR_TOKEN);
    expect(screen.queryByRole('button', { name: 'Составить письмо' })).toBeNull();
    expect(emailsApi.fetchClientEmailDrafts).not.toHaveBeenCalled();
  });

  it('кнопка стоит в actions ПЕРЕД «Записать контакт»', async () => {
    const { container } = await openCard(ADMIN_TOKEN);
    const actions = container.querySelector('.page-header-actions');
    const labels = Array.from(actions.querySelectorAll('button, a')).map((el) => el.textContent.trim());
    expect(labels.indexOf('Составить письмо')).toBeLessThan(labels.indexOf('Записать контакт'));
  });
});

describe('EmailComposeModal: выбор шаблона и поля extras', () => {
  it('список радио-карт; в теме для показа подставлены организация и код КЦР; получатель префиллен', async () => {
    await openComposeModal();
    const first = screen.getByRole('radio', { name: /Если не дозвонились/ });
    expect(first.checked).toBe(true);
    // доступное имя радио — текст карточки: в теме подставлены организация и код КЦР
    expect(first.closest('label').textContent).toContain('АНО «АксюмаАльянс»');
    expect(first.closest('label').textContent).toContain('TST00498');
    expect(screen.getByRole('radio', { name: /Письмо после успешного звонка/ })).not.toBeNull();
    expect(screen.getByRole('radio', { name: /клиент запросил адженду/ })).not.toBeNull();
    expect(screen.getByLabelText(/^Получатель/).value).toBe('smirnova@axs.ru');
  });

  // Период, ссылки и адреса больше не вводит оператор: период берёт бэкенд из среза,
  // ссылки и адреса — ml-сервис из своего окружения. Оператор видит только extras шаблона.
  const REMOVED_FIELD_LABELS = [
    'Отчётный период',
    'Ссылка на сервис Докси',
    'Ссылка на инструкцию',
    'Адрес для экспедиторской службы',
    'Адрес Почты России',
  ];

  function expectNoRemovedFields() {
    for (const label of REMOVED_FIELD_LABELS) {
      expect(screen.queryByRole('textbox', { name: new RegExp(`^${label}`) })).toBeNull();
    }
  }

  it('CALL_MISSED: ни одного extra-поля — период, ссылки и адреса в модалке отсутствуют', async () => {
    const { container } = await openComposeModal();
    expectNoRemovedFields();
    expect(container.querySelector('.email-extras')).toBeNull();
  });

  it('MEETING_AGENDA: тоже ни одного extra-поля', async () => {
    const { container } = await openComposeModal();
    fireEvent.click(screen.getByRole('radio', { name: /клиент запросил адженду/ }));
    expectNoRemovedFields();
    expect(container.querySelector('.email-extras')).toBeNull();
  });

  it('CALL_SUMMARY: ровно одно extra-поле — «Срок передачи документов»', async () => {
    const { container } = await openComposeModal();
    fireEvent.click(screen.getByRole('radio', { name: /Письмо после успешного звонка/ }));
    expectNoRemovedFields();
    const extraInputs = container.querySelectorAll('.email-extras input');
    expect(extraInputs.length).toBe(1);
    expect(extraInputs[0].required).toBe(true);
    expect(screen.getByRole('textbox', { name: /^Срок передачи документов/ }).value).toBe('');
  });

  it('Esc закрывает модалку', async () => {
    await openComposeModal();
    fireEvent.keyDown(window, { key: 'Escape' });
    expect(screen.queryByRole('dialog')).toBeNull();
  });
});

describe('EmailComposeModal: сабмит', () => {
  it('сабмит CALL_MISSED: createEmailDraft с extras: {}, drafts перезагружаются, модалка закрывается и показан блок ревью', async () => {
    emailsApi.fetchClientEmailDrafts
      .mockResolvedValueOnce([]) // загрузка при открытии карточки
      .mockResolvedValueOnce([PENDING_DRAFT]); // перезагрузка после составления
    await openComposeModal();

    fireEvent.click(screen.getByRole('button', { name: 'Составить письмо с помощью ИИ' }));

    await screen.findByRole('heading', { name: 'Письмо на отправку' });
    expect(emailsApi.createEmailDraft).toHaveBeenCalledTimes(1);
    expect(emailsApi.createEmailDraft).toHaveBeenCalledWith(501, {
      templateCode: 'CALL_MISSED',
      recipientEmail: 'smirnova@axs.ru',
      extras: {},
    });
    expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(screen.getByText('Получатель: smirnova@axs.ru')).not.toBeNull();
  });

  it('сабмит MEETING_AGENDA тоже уходит с extras: {}', async () => {
    emailsApi.fetchClientEmailDrafts
      .mockResolvedValueOnce([]) // загрузка при открытии карточки
      .mockResolvedValueOnce([PENDING_DRAFT]); // перезагрузка после составления
    await openComposeModal();
    fireEvent.click(screen.getByRole('radio', { name: /клиент запросил адженду/ }));
    fireEvent.click(screen.getByRole('button', { name: 'Составить письмо с помощью ИИ' }));

    await screen.findByRole('heading', { name: 'Письмо на отправку' });
    expect(emailsApi.createEmailDraft).toHaveBeenCalledWith(501, {
      templateCode: 'MEETING_AGENDA',
      recipientEmail: 'smirnova@axs.ru',
      extras: {},
    });
  });

  it('сабмит CALL_SUMMARY без «Срок передачи документов» не уходит к API; после заполнения — extras: { deadline }', async () => {
    emailsApi.fetchClientEmailDrafts
      .mockResolvedValueOnce([]) // загрузка при открытии карточки
      .mockResolvedValueOnce([PENDING_DRAFT]); // перезагрузка после составления
    await openComposeModal();
    fireEvent.click(screen.getByRole('radio', { name: /Письмо после успешного звонка/ }));
    const submit = screen.getByRole('button', { name: 'Составить письмо с помощью ИИ' });

    // обязательное extra пусто — браузерная валидация не даёт форме отправиться
    fireEvent.click(submit);
    expect(emailsApi.createEmailDraft).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeNull();

    fireEvent.change(screen.getByRole('textbox', { name: /^Срок передачи документов/ }), {
      target: { value: 'до 20 декабря 2026 г.' },
    });
    fireEvent.click(submit);

    await screen.findByRole('heading', { name: 'Письмо на отправку' });
    expect(emailsApi.createEmailDraft).toHaveBeenCalledTimes(1);
    expect(emailsApi.createEmailDraft).toHaveBeenCalledWith(501, {
      templateCode: 'CALL_SUMMARY',
      recipientEmail: 'smirnova@axs.ru',
      extras: { deadline: 'до 20 декабря 2026 г.' },
    });
  });

  it('пока ИИ заполняет письмо — кнопка disabled с текстом «ИИ заполняет письмо…», повторный сабмит не уходит', async () => {
    emailsApi.createEmailDraft.mockImplementationOnce(() => new Promise(() => {}));
    await openComposeModal();
    const submit = screen.getByRole('button', { name: 'Составить письмо с помощью ИИ' });
    fireEvent.click(submit);
    await screen.findByRole('button', { name: /ИИ заполняет письмо/ });
    const busy = screen.getByRole('button', { name: /ИИ заполняет письмо/ });
    expect(busy.disabled).toBe(true);
    fireEvent.click(busy);
    expect(emailsApi.createEmailDraft).toHaveBeenCalledTimes(1);
  });

  it('ошибка составления: ErrorBox внутри модалки, модалка не закрывается', async () => {
    emailsApi.createEmailDraft.mockRejectedValueOnce({
      code: 'EMAIL_EXTRA_REQUIRED',
      message: 'Отчётный период не найден: у клиента нет ни одного среза',
    });
    await openComposeModal();
    fireEvent.click(screen.getByRole('button', { name: 'Составить письмо с помощью ИИ' }));
    await screen.findByRole('alert');
    expect(screen.getByRole('alert').textContent).toBe('Отчётный период не найден: у клиента нет ни одного среза');
    expect(screen.queryByRole('dialog')).not.toBeNull();
    expect(emailsApi.fetchClientEmailDrafts).toHaveBeenCalledTimes(1);
  });
});

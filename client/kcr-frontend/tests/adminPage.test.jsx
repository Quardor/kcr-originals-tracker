import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, fireEvent, render, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import AdminPage from '@repo/pages/AdminPage/AdminPage.jsx';

const USERS = [
  { id: 1, username: 'admin', displayName: 'Мария Петрова', role: 'ADMIN' },
  { id: 2, username: 'opetrova', displayName: 'Ольга Смирнова', role: 'OPERATOR' },
];

// Клиенты пользователя id=2 в форме ClientResponse реестра.
const USER2_CLIENTS = [
  { id: 101, kcrCode: 'TST00498', inn: '3965385842', organizationName: 'АНО «АксюмаАльянс»' },
  { id: 103, kcrCode: 'TST00500', inn: '2310056781', organizationName: null },
  { id: 104, kcrCode: 'TST00501', inn: '7724312210', organizationName: 'ООО «Торговый дом МеталлКомплект»' },
];

const fetchUsersMock = vi.fn().mockResolvedValue(USERS);
const countInWorkMock = vi.fn(async (userId) => (userId === 2 ? 3 : 0));
const createUserMock = vi.fn().mockResolvedValue({ id: 3 });
const releaseMock = vi.fn().mockResolvedValue({ userId: 2, releasedCount: 3 });
const releaseClientMock = vi.fn().mockResolvedValue({});
const clientsPageMock = vi.fn(async (params) => {
  const content = params?.assigneeId === 2 ? USER2_CLIENTS : [];
  return { content, page: 0, size: 100, totalElements: content.length, totalPages: 1 };
});
const apiFetchMock = vi.fn().mockResolvedValue({});

vi.mock('@repo/api/claims', () => ({
  fetchUsers: (...args) => fetchUsersMock(...args),
}));

vi.mock('@repo/api/admin', () => ({
  countClientsInWork: (...args) => countInWorkMock(...args),
  createUser: (...args) => createUserMock(...args),
  releaseClientsByUser: (...args) => releaseMock(...args),
  releaseClient: (...args) => releaseClientMock(...args),
}));

vi.mock('@repo/api/clients', () => ({
  fetchClients: (...args) => clientsPageMock(...args),
}));

vi.mock('@repo/api/client', () => ({
  apiFetch: (...args) => apiFetchMock(...args),
}));

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  fetchUsersMock.mockClear();
  fetchUsersMock.mockResolvedValue(USERS);
  countInWorkMock.mockClear();
  countInWorkMock.mockImplementation(async (userId) => (userId === 2 ? 3 : 0));
  createUserMock.mockClear();
  createUserMock.mockResolvedValue({ id: 3 });
  releaseMock.mockClear();
  releaseMock.mockResolvedValue({ userId: 2, releasedCount: 3 });
  releaseClientMock.mockClear();
  releaseClientMock.mockResolvedValue({});
  clientsPageMock.mockClear();
  clientsPageMock.mockImplementation(async (params) => {
    const content = params?.assigneeId === 2 ? USER2_CLIENTS : [];
    return { content, page: 0, size: 100, totalElements: content.length, totalPages: 1 };
  });
  apiFetchMock.mockClear();
  apiFetchMock.mockResolvedValue({});
});

function renderAdmin() {
  return render(
    <MemoryRouter>
      <AdminPage />
    </MemoryRouter>
  );
}

function userRows(container) {
  return Array.from(container.querySelectorAll('.admin-users-table tbody tr')).filter(
    (row) => !row.classList.contains('admin-expanded-row')
  );
}

function cellsOf(row) {
  return Array.from(row.querySelectorAll('td')).map((td) => td.textContent.trim());
}

async function renderLoaded() {
  const view = renderAdmin();
  await waitFor(() => {
    expect(view.container.querySelector('.admin-users-table')).not.toBeNull();
  });
  return view;
}

function expandUser(container, index) {
  const row = userRows(container)[index];
  fireEvent.click(row);
  return row;
}

describe('AdminPage: раскладка страницы', () => {
  it('форма создания («Новый пользователь») стоит выше списка пользователей', async () => {
    const { container } = await renderLoaded();

    const cards = container.querySelectorAll('.card');
    expect(cards.length).toBe(2);
    expect(cards[0].querySelector('h2').textContent).toBe('Новый пользователь');
    expect(cards[1].querySelector('h2').textContent).toBe('Пользователи');
    // первый card в DOM раньше второго
    expect(cards[0].compareDocumentPosition(cards[1]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // форма внутри первой карточки, таблица — внутри второй
    expect(cards[0].querySelector('form')).not.toBeNull();
    expect(cards[1].querySelector('.admin-users-table')).not.toBeNull();
  });

  it('пока грузится — спиннер; при ошибке загрузки — error-box', async () => {
    fetchUsersMock.mockRejectedValueOnce(new Error('boom'));
    const first = renderAdmin();
    await waitFor(() => {
      expect(first.container.querySelector('.error-box')).not.toBeNull();
    });
    first.unmount();

    const pending = renderAdmin();
    expect(pending.container.querySelector('.spinner-wrap')).not.toBeNull();
    await waitFor(() => {
      expect(pending.container.querySelector('.admin-users-table')).not.toBeNull();
    });
  });
});

describe('AdminPage: таблица пользователей', () => {
  it('рендерит каретку, username, displayName, роль по-русски, счётчик «в работе» и массовое «Освободить (N)»', async () => {
    const { container } = await renderLoaded();

    const rows = userRows(container);
    expect(rows).toHaveLength(2);
    expect(cellsOf(rows[0])).toEqual(['▸', 'admin', 'Мария Петрова', 'Администратор', '0', 'Освободить (0)']);
    expect(cellsOf(rows[1])).toEqual(['▸', 'opetrova', 'Ольга Смирнова', 'Оператор', '3', 'Освободить (3)']);
    expect(countInWorkMock).toHaveBeenCalledWith(2);
    // списки клиентов не запрашиваются, пока строки не раскрыты (ленивая загрузка)
    expect(clientsPageMock).not.toHaveBeenCalled();
    // раскрытых строк нет
    expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(0);
  });
});

describe('AdminPage: раскрытие пользователя и его клиенты', () => {
  it('клик по строке/каретке раскрывает список клиентов: ленивый fetchClients с assigneeId и состав ячейки «Клиент / ИНН»', async () => {
    const { container } = await renderLoaded();

    expandUser(container, 1);

    await waitFor(() => {
      expect(clientsPageMock).toHaveBeenCalledTimes(1);
    });
    expect(clientsPageMock).toHaveBeenCalledWith({ assigneeId: 2, page: 0, size: 100 });

    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(1);
    });
    // ячейка клиента собрана как в реестре: ссылка client-name + код/ИНН в cell-code
    const expanded = container.querySelector('.admin-expanded-row');
    const link = expanded.querySelector('.cell-stack .client-name');
    expect(link.textContent).toBe('АНО «АксюмаАльянс»');
    const code = expanded.querySelector('.cell-stack .cell-code');
    expect(code.textContent).toBe('TST00498 · 3965385842');
    // у клиента без organizationName названием становится код KCR
    const nullNameLink = Array.from(expanded.querySelectorAll('.client-name')).find(
      (a) => a.textContent === 'TST00500'
    );
    expect(nullNameLink).toBeDefined();
    // у каждой строки клиента — своя кнопка «Освободить»
    expect(expanded.querySelectorAll('.admin-client-row')).toHaveLength(3);
    expect(expanded.querySelectorAll('.admin-client-row .btn').length).toBe(3);
    expect(expanded.querySelector('.admin-client-row .btn').textContent).toBe('Освободить');

    // каретка переключилась
    const row = userRows(container)[1];
    expect(row.querySelector('.admin-caret').textContent).toBe('▾');
    expect(row.querySelector('.admin-caret').getAttribute('aria-expanded')).toBe('true');
  });

  it('клик по каретке тоже раскрывает строку; несколько строк раскрываются одновременно; повторное раскрытие не перезапрашивает', async () => {
    const { container } = await renderLoaded();

    // раскрытие по клику на каретку (а не по строке)
    fireEvent.click(userRows(container)[1].querySelector('.admin-caret'));
    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(1);
    });

    // одновременно раскрываем и первого пользователя
    expandUser(container, 0);
    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(2);
    });
    expect(container.textContent).toContain('Нет клиентов в работе');

    // сворачиваем и раскрываем снова — данные закешированы, второй запрос не уходит
    expandUser(container, 1); // свернуть
    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(1);
    });
    expandUser(container, 1); // раскрыть
    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(2);
    });
    expect(clientsPageMock).toHaveBeenCalledTimes(2); // по одному на каждого пользователя
  });

  it('ошибка загрузки списка — error-box с повтором при следующем раскрытии', async () => {
    clientsPageMock.mockRejectedValueOnce(new Error('Сервер недоступен'));
    const { container } = await renderLoaded();

    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row .error-box')).not.toBeNull();
    });
    expect(container.querySelector('.admin-expanded-row .error-box').textContent).toContain('Сервер недоступен');

    // свернуть и раскрыть снова — повторная загрузка, теперь успешная
    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(0);
    });
    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row .admin-client-row')).not.toBeNull();
    });
    expect(clientsPageMock).toHaveBeenCalledTimes(2);
  });

  it('если totalElements > 100, показаны первые 100 и приписка «Показаны первые 100 из N»', async () => {
    clientsPageMock.mockResolvedValueOnce({
      content: USER2_CLIENTS,
      page: 0,
      size: 100,
      totalElements: 150,
      totalPages: 2,
    });
    const { container } = await renderLoaded();

    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-clients-note')).not.toBeNull();
    });
    const note = container.querySelector('.admin-clients-note');
    expect(note.className).toContain('muted');
    expect(note.textContent).toBe('Показаны первые 100 из 150');
  });
});

describe('AdminPage: освобождение одного клиента из раскрытого списка', () => {
  it('после подтверждения вызывает releaseClient с id клиента, убирает строку и обновляет счётчик', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true);
    const { container } = await renderLoaded();

    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row .admin-client-row')).not.toBeNull();
    });

    const clientRow = container.querySelector('.admin-expanded-row .admin-client-row');
    // счётчик после освобождения должен прийти уже обновлённым
    countInWorkMock.mockImplementation(async (userId) => (userId === 2 ? 2 : 0));
    fireEvent.click(clientRow.querySelector('.btn'));

    await waitFor(() => {
      expect(releaseClientMock).toHaveBeenCalledTimes(1);
    });
    expect(releaseClientMock).toHaveBeenCalledWith(101);
    expect(confirmSpy).toHaveBeenCalledTimes(1);
    expect(confirmSpy.mock.calls[0][0]).toContain('АНО «АксюмаАльянс»');
    expect(confirmSpy.mock.calls[0][0]).toContain('Ольга Смирнова');

    // строка клиента исчезла из раскрытого списка
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row').textContent).not.toContain('АНО «АксюмаАльянс»');
    });
    expect(container.querySelectorAll('.admin-expanded-row .admin-client-row')).toHaveLength(2);

    // success-box с именем клиента
    await waitFor(() => {
      expect(container.querySelector('.success-box').textContent).toContain('АНО «АксюмаАльянс»');
    });

    // счётчик перезапрошен и уменьшился: 3 → 2, кнопка массового освобождения тоже
    await waitFor(() => {
      expect(cellsOf(userRows(container)[1])[4]).toBe('2');
    });
    expect(countInWorkMock.mock.calls.filter(([id]) => id === 2).length).toBeGreaterThanOrEqual(2);
    expect(container.textContent).toContain('Освободить (2)');
  });

  it('отмена в confirm не отправляет запрос и не меняет список', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false);
    const { container } = await renderLoaded();

    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row .admin-client-row')).not.toBeNull();
    });

    fireEvent.click(container.querySelector('.admin-expanded-row .admin-client-row .btn'));

    await waitFor(() => {
      expect(releaseClientMock).not.toHaveBeenCalled();
    });
    expect(container.querySelectorAll('.admin-expanded-row .admin-client-row')).toHaveLength(3);
    expect(container.querySelector('.success-box')).toBeNull();
    expect(container.querySelector('.error-box')).toBeNull();
  });

  it('ошибка освобождения показывается через error-box, строка остаётся', async () => {
    releaseClientMock.mockRejectedValueOnce({ status: 500, message: 'Сервер упал' });
    vi.spyOn(window, 'confirm').mockReturnValue(true);
    const { container } = await renderLoaded();

    expandUser(container, 1);
    await waitFor(() => {
      expect(container.querySelector('.admin-expanded-row .admin-client-row')).not.toBeNull();
    });

    fireEvent.click(container.querySelector('.admin-expanded-row .admin-client-row .btn'));

    await waitFor(() => {
      expect(container.querySelector('.error-box')).not.toBeNull();
    });
    expect(container.querySelector('.error-box').textContent).toContain('Сервер упал');
    // строка клиента осталась в списке
    expect(container.querySelectorAll('.admin-expanded-row .admin-client-row')).toHaveLength(3);
    expect(releaseClientMock).toHaveBeenCalledTimes(1);
  });
});

describe('AdminPage: контракт releaseClient', () => {
  it('releaseClient шлёт PATCH /clients/{id}/assignment с телом { assigneeId: null }', async () => {
    // реальная функция из api/admin (не мок), apiFetch подменён моком выше
    const realAdmin = await vi.importActual('@repo/api/admin');
    await realAdmin.releaseClient(104);
    expect(apiFetchMock).toHaveBeenCalledWith('/clients/104/assignment', {
      method: 'PATCH',
      body: { assigneeId: null },
    });
  });
});

describe('AdminPage: массовое освобождение клиентов пользователя', () => {
  it('после подтверждения вызывает release-by-user с userId, показывает releasedCount, обновляет счётчики и не раскрывает строку', async () => {
    const confirmSpy = vi.spyOn(window, 'confirm').mockReturnValue(true);
    const { container, getByText } = await renderLoaded();

    const releaseButton = Array.from(container.querySelectorAll('button')).find((b) =>
      b.textContent.includes('Освободить (3)')
    );
    expect(releaseButton).toBeDefined();
    fireEvent.click(releaseButton);

    await waitFor(() => {
      expect(releaseMock).toHaveBeenCalledTimes(1);
      expect(releaseMock).toHaveBeenCalledWith(2);
    });
    expect(confirmSpy.mock.calls[0][0]).toContain('Ольга Смирнова');
    expect(confirmSpy.mock.calls[0][0]).toContain('3');

    await waitFor(() => {
      expect(getByText('Освобождено клиентов: 3')).not.toBeNull();
    });
    await waitFor(() => {
      expect(countInWorkMock.mock.calls.filter(([id]) => id === 2).length).toBeGreaterThanOrEqual(2);
    });
    // клик по кнопке не раскрыл строку пользователя
    expect(container.querySelectorAll('.admin-expanded-row')).toHaveLength(0);
  });

  it('отмена в confirm массового освобождения не отправляет запрос', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(false);
    const { container } = await renderLoaded();

    const releaseButton = Array.from(container.querySelectorAll('button')).find((b) =>
      b.textContent.includes('Освободить (3)')
    );
    fireEvent.click(releaseButton);

    await waitFor(() => {
      expect(releaseMock).not.toHaveBeenCalled();
    });
  });
});

describe('AdminPage: форма создания пользователя', () => {
  function fillForm(container, values) {
    const inputs = container.querySelectorAll('.admin-create-grid input');
    // порядок: логин, отображаемое имя, пароль, email
    const [username, displayName, password, email] = inputs;
    fireEvent.change(username, { target: { value: values.username } });
    fireEvent.change(displayName, { target: { value: values.displayName } });
    fireEvent.change(password, { target: { value: values.password } });
    fireEvent.change(email, { target: { value: values.email ?? '' } });
  }

  it('клиентская валидация по контракту: короткий логин/пароль, пустое имя — запрос не уходит', async () => {
    const { container } = await renderLoaded();

    const submit = () => fireEvent.submit(container.querySelector('.card form'));

    fillForm(container, { username: 'ab', displayName: 'Имя', password: 'longenough1' });
    submit();
    expect(container.querySelector('.error-box').textContent).toContain('Логин');

    fillForm(container, { username: 'abc', displayName: '', password: 'longenough1' });
    submit();
    expect(container.querySelector('.error-box').textContent).toContain('Отображаемое имя');

    fillForm(container, { username: 'abc', displayName: 'Имя', password: 'short' });
    submit();
    expect(container.querySelector('.error-box').textContent).toContain('Пароль');
    expect(createUserMock).not.toHaveBeenCalled();
  });

  it('успешное создание: createUser с телом контракта, таблица обновлена, форма сброшена', async () => {
    const { container } = await renderLoaded();

    fillForm(container, { username: '  isidorov ', displayName: 'Иван Сидоров', password: 'password123', email: 'i@kcr.ru' });
    fireEvent.submit(container.querySelector('.card form'));

    await waitFor(() => {
      expect(createUserMock).toHaveBeenCalledTimes(1);
      expect(createUserMock.mock.calls[0][0]).toEqual({
        username: 'isidorov',
        displayName: 'Иван Сидоров',
        password: 'password123',
        role: 'OPERATOR',
        email: 'i@kcr.ru',
      });
    });
    await waitFor(() => {
      expect(container.querySelector('.success-box').textContent).toBe('Пользователь создан');
    });
    // таблица перезапрошена (fetchUsers минимум 2 раза) и форма очищена
    expect(fetchUsersMock.mock.calls.length).toBeGreaterThanOrEqual(2);
    const inputs = container.querySelectorAll('.admin-create-grid input');
    expect(inputs[0].value).toBe('');
    expect(inputs[1].value).toBe('');
  });

  it('ошибка 409 от сервера показывается через error-box (текст сервера)', async () => {
    createUserMock.mockRejectedValueOnce({ status: 409, code: 'USERNAME_ALREADY_TAKEN', message: 'Имя пользователя уже занято' });
    const { container } = await renderLoaded();

    fillForm(container, { username: 'admin', displayName: 'Дубль', password: 'password123' });
    fireEvent.submit(container.querySelector('.card form'));

    await waitFor(() => {
      expect(container.querySelector('.error-box').textContent).toContain('Имя пользователя уже занято');
    });
  });
});

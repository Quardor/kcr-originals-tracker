// Локальные фикстуры для новых тестов редизайна /call-list (не редактирует fixtures/clients.js).

// 45 клиентов для клиентской пагинации (20/50/100 на страницу) и для конвейера
// «По описанию» → предпросмотр → закрепление.
function makeCallList45() {
  return Array.from({ length: 45 }, (_, i) => ({
    clientId: 600 + i,
    kcrCode: `GEN00${600 + i}`,
    inn: String(1000000000 + i * 7919),
    organizationName: `Клиент ${String(i + 1).padStart(2, '0')} ООО «Ромашка»`,
    stage: 'FIRST_CALL',
    clientType: 'VIP',
    assigneeId: i % 3 === 0 ? null : 7,
    assigneeUsername: i % 3 === 0 ? null : 'opetrova',
    totalDocuments: ((i * 7) % 53) + 1,
    notTransferredDocuments: (i * 3) % 12,
    percentNotTransferred: ((i * 13) % 40) + 0.5,
    dynamicsCategory: 'PERSISTENT',
  }));
}

export const callList45 = makeCallList45();

// В работе 30 из 45 (assigneeId проставлен всем, кроме каждого третьего) — сервер считает
// по всему списку, а не по срезу страницы.
export const callList45InWorkCount = callList45.filter((c) => c.assigneeId != null).length;

export const callList45Summary = {
  totalClients: callList45.length,
  inWorkCount: callList45InWorkCount,
  updatedAt: '2026-12-01T10:00:00Z',
  updatedByDisplayName: 'admin',
  clients: callList45,
};

// Ответ GET /worklist/call-list?page&size после перехода на серверную пагинацию:
// clients — срез запрошенной страницы, totalElements/totalPages — по всему списку,
// inWorkCount — занятые по всему списку (сводка не зависит от страницы).
export function callList45Page(page, size = 20) {
  const total = callList45.length;
  const totalPages = Math.max(1, Math.ceil(total / size));
  const from = Math.min(page * size, total);
  return {
    totalClients: total,
    inWorkCount: callList45InWorkCount,
    updatedAt: '2026-12-01T10:00:00Z',
    updatedByDisplayName: 'admin',
    clients: callList45.slice(from, Math.min(from + size, total)),
    page,
    size,
    totalElements: total,
    totalPages,
  };
}

// Ответ POST /worklist/generate: список целиком, size равен числу закреплённых клиентов
// (не вариант 20/50/100) — в пагинацию такой ответ попадать не должен.
export const callList45Generated = {
  totalClients: callList45.length,
  inWorkCount: callList45InWorkCount,
  updatedAt: '2026-12-01T10:00:00Z',
  updatedByDisplayName: 'admin',
  clients: callList45,
  page: 0,
  size: callList45.length,
  totalElements: callList45.length,
  totalPages: 1,
};

// Пустой закреплённый список в новой форме (после очистки).
export const emptyCallListPage = {
  totalClients: 0,
  inWorkCount: 0,
  updatedAt: null,
  updatedByDisplayName: null,
  clients: [],
  page: 0,
  size: 20,
  totalElements: 0,
  totalPages: 0,
};

// Ответ ml-помощника теперь — условия отбора: prioritize({ prompt }) → { criteria },
// дальше критерии без изменений уходят в worklist preview/generate.

// Критерии с несколькими условиями; false — тоже условие (чип показывается),
// null и пустой массив — критерий не применяется (чипа нет).
export const prioritizeCriteria = {
  minUntransferredPercent: 25,
  maxUntransferredPercent: null,
  inWork: false,
  assigned: null,
  nextContactOverdue: false,
  hasDebt: false,
  clientTypes: ['TECH_PARTNER'],
  excludeClientTypes: ['VIP'],
  dynamicsCategories: ['PERSISTENT'],
};

// Подписи чипов ровно в порядке критериев (включая false-значения).
export const prioritizeCriteriaChips = [
  'Тип клиента: Техпартнёр',
  'Кроме типа: VIP',
  'Категория динамики: Сохраняется длительно',
  'Непередано: от 25%',
  'Без долга',
  'Не в работе',
  'Контакт не просрочен',
];

// Пустой ответ: ни одного условия — предпросмотр не запускается.
export const prioritizeCriteriaEmpty = {};

// Все значения пусты — считается тем же пустым ответом.
export const prioritizeCriteriaAllEmpty = { hasDebt: null, clientTypes: [] };

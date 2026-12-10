// Общие фикстуры для тестов стенда и превью: одни и те же организации в двух формах API.
// stage — значения enum WorkStage (labels.WORK_STAGES), dynamicsCategory — DynamicsCategory
// (labels.DYNAMICS_CATEGORY_LABELS), clientTypes — массив VIP | TECH_PARTNER | WORKS_VIA_MP |
// NEWCOMER (ручные типы) + isNewcomer — вычисленный сервером авто-«Новичок» (по дате начала
// работы); отображаемые типы = clientTypes ∪ (isNewcomer ? ['NEWCOMER'] : []).

export const callListClients = [
  {
    clientId: 501,
    kcrCode: 'TST00498',
    inn: '3965385842',
    organizationName: 'АНО «АксюмаАльянс»',
    stage: 'FIRST_CALL',
    clientType: 'NEWCOMER',
    assigneeId: 2,
    assigneeUsername: 'opetrova',
    assigneeDisplayName: 'Ольга Петрова',
    totalDocuments: 42,
    notTransferredDocuments: 7,
    percentNotTransferred: 16.7,
    dynamicsCategory: 'NEWCOMER_RISK',
  },
  {
    clientId: 502,
    kcrCode: 'TST00499',
    inn: '6651123456',
    organizationName:
      'Акционерное общество «Научно-исследовательский и проектно-технологический институт прикладной автоматики и телемеханики»',
    stage: 'CLAIM_WORK',
    clientType: 'VIP',
    assigneeId: 3,
    assigneeUsername: 'isidorov',
    assigneeDisplayName: 'Иван Сидоров',
    totalDocuments: 118,
    notTransferredDocuments: 34,
    percentNotTransferred: 28.8,
    dynamicsCategory: 'PERSISTENT',
  },
  {
    clientId: 503,
    kcrCode: 'TST00500',
    inn: '2310056781',
    organizationName: null,
    stage: 'IN_POOL',
    clientType: 'WORKS_VIA_MP',
    assigneeId: null,
    assigneeUsername: null,
    totalDocuments: 15,
    notTransferredDocuments: 4,
    percentNotTransferred: 26.7,
    dynamicsCategory: 'UNCHANGED_OR_GROWING',
  },
  {
    clientId: 504,
    kcrCode: 'TST00501',
    inn: '7724312210',
    organizationName: 'ООО «Торговый дом МеталлКомплект»',
    stage: 'WAITING_CLIENT_DEADLINE',
    clientType: 'TECH_PARTNER',
    assigneeId: 3,
    assigneeUsername: 'isidorov',
    assigneeDisplayName: 'Иван Сидоров',
    totalDocuments: 63,
    notTransferredDocuments: 9,
    percentNotTransferred: 14.3,
    dynamicsCategory: 'DECREASING',
  },
  {
    clientId: 505,
    kcrCode: 'TST00502',
    inn: '5260412345',
    organizationName: 'АО «Северная пищевая индустрия»',
    stage: 'SECOND_CALL',
    clientType: 'VIP',
    assigneeId: null,
    assigneeUsername: null,
    totalDocuments: 27,
    notTransferredDocuments: 5,
    percentNotTransferred: 18.5,
    dynamicsCategory: 'REAPPEARED',
  },
  {
    clientId: 506,
    kcrCode: 'TST00503',
    inn: '3664067890',
    organizationName: 'ИП Смирнов Алексей Владимирович',
    stage: 'RECHECK',
    clientType: 'NEWCOMER',
    assigneeId: 1,
    assigneeUsername: 'admin',
    assigneeDisplayName: 'Мария Петрова',
    totalDocuments: 9,
    notTransferredDocuments: 3,
    percentNotTransferred: 33.3,
    dynamicsCategory: 'FIRST_OCCURRENCE',
  },
];

// CallListResponse: единый закреплённый список на обзвон.
export const callListSummary = {
  totalClients: callListClients.length,
  updatedAt: '2026-12-03T18:40:00Z',
  updatedByDisplayName: 'admin',
  clients: callListClients,
};

// Пустой закреплённый список (пустое состояние таблицы).
export const emptyCallList = { totalClients: 0, updatedAt: null, updatedByDisplayName: null, clients: [] };

// Те же организации в форме ClientResponse для реестра (id вместо clientId,
// плюс clientTypes/isNewcomer/workStartDate, manager, nextContactAt, kcrActive/kcrBlocked).
const NEXT_CONTACT = ['2026-12-04', '2026-11-28', null, '2026-12-09', null, '2026-12-06'];
const MANAGERS = ['Ковалёва', 'Иванов', null, 'Смирнова', 'Иванов', null];
// Ручные типы; авто-новичок (isNewcomer) перекрывается ручным NEWCOMER у 501 — проверка дублей.
const MANUAL_TYPES = [
  ['NEWCOMER'],
  ['VIP'],
  ['WORKS_VIA_MP'],
  ['TECH_PARTNER', 'WORKS_VIA_MP'],
  ['VIP'],
  [],
];
const AUTO_NEWCOMER = [true, false, false, false, false, true];
const WORK_START_DATE = ['2026-08-01', null, null, '2025-03-15', null, '2026-09-10'];

export const registryClients = callListClients.map((client, i) => ({
  id: client.clientId,
  kcrCode: client.kcrCode,
  inn: client.inn,
  organizationName: client.organizationName,
  stage: client.stage,
  clientTypes: MANUAL_TYPES[i],
  isNewcomer: AUTO_NEWCOMER[i],
  workStartDate: WORK_START_DATE[i],
  assigneeId: client.assigneeId,
  assigneeUsername: client.assigneeUsername,
  assigneeDisplayName: client.assigneeDisplayName,
  manager: client.assigneeId ? MANAGERS[i] : null,
  nextContactAt: client.assigneeId ? NEXT_CONTACT[i] : null,
  kcrActive: true,
  kcrBlocked: i === 1,
}));

// GET /users (UserResponse) — справочник пользователей превью.
export const previewUsers = [
  { id: 1, username: 'admin', displayName: 'Мария Петрова', role: 'ADMIN' },
  { id: 2, username: 'opetrova', displayName: 'Ольга Петрова', role: 'OPERATOR' },
  { id: 3, username: 'isidorov', displayName: 'Иван Сидоров', role: 'OPERATOR' },
];

// PageResponse реестра: GET /clients.
export const clientsPageResponse = {
  content: registryClients,
  page: 0,
  size: 20,
  totalElements: registryClients.length,
  totalPages: 1,
};

// GET /worklist/today (используется useRegistryStats с size=1 — важен только totalElements).
export const todayWorklist = {
  content: [],
  page: 0,
  size: 1,
  totalElements: 2,
  totalPages: 1,
};

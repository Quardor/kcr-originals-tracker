package ru.quard0r.kcrbackend.imports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import ru.quard0r.kcrbackend.clients.events.ClientEvent;
import ru.quard0r.kcrbackend.clients.events.ClientEventRepository;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;
import ru.quard0r.kcrbackend.snapshots.DynamicsService;
import ru.quard0r.kcrbackend.snapshots.NewcomerPolicy;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class SnapshotImportServiceTest {

    private static final LocalDate SNAPSHOT_DATE = LocalDate.of(2026, 10, 20);
    private static final String PERIOD = "1 кв 2026";
    private static final List<String> FILE_CODES = List.of("AAA11111", "BBB22222", "CCC33333");
    private static final List<Long> MATCHED_IDS = List.of(1L, 2L);

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private DocumentTransferSnapshotRepository snapshotRepository;

    @Mock
    private ClientEventRepository eventRepository;

    @Spy
    private DynamicsService dynamicsService = new DynamicsService();

    @Captor
    private ArgumentCaptor<List<DocumentTransferSnapshot>> savedSnapshots;

    @Captor
    private ArgumentCaptor<List<ClientEvent>> savedEvents;

    @InjectMocks
    private SnapshotImportService importService;

    private final Client first = client(1L, "AAA11111");
    private final Client second = client(2L, "BBB22222");
    private final User author = User.builder()
            .id(9L)
            .username("admin")
            .password("password123")
            .role(Role.ADMIN)
            .build();

    @Test
    void parseReadsCommandsFromSingleSheetWorkbook() throws Exception {
        ParseResult<SnapshotCreateCommand> result = importService.parse(file(false), SNAPSHOT_DATE, PERIOD);

        assertTrue(result.getIssues().isEmpty());
        assertTrue(result.getSkippedSheets().isEmpty());
        assertEquals(
                FILE_CODES,
                result.getCommands().stream()
                        .map(SnapshotCreateCommand::kcrCode)
                        .toList());
        assertEquals(
                List.of(PERIOD, PERIOD, PERIOD),
                result.getCommands().stream()
                        .map(SnapshotCreateCommand::reportingPeriod)
                        .toList());
        assertEquals(
                List.of(SNAPSHOT_DATE, SNAPSHOT_DATE, SNAPSHOT_DATE),
                result.getCommands().stream()
                        .map(SnapshotCreateCommand::snapshotDate)
                        .toList());
        assertEquals(
                List.of(12, 7, 5),
                result.getCommands().stream()
                        .map(SnapshotCreateCommand::notTransferredDocuments)
                        .toList());
    }

    @Test
    void parseCarriesFileTotalsIntoCommands() throws Exception {
        ParseResult<SnapshotCreateCommand> result = importService.parse(file(true), SNAPSHOT_DATE, PERIOD);

        assertEquals(
                List.of(3419, 2928, 3100),
                result.getCommands().stream()
                        .map(SnapshotCreateCommand::totalDocuments)
                        .toList());
    }

    @Test
    void parseRejectsEmptyFileWithImportFileRequired() {
        DomainException error = assertThrows(
                DomainException.class,
                () -> importService.parse(new MockMultipartFile("file", new byte[0]), SNAPSHOT_DATE, PERIOD));

        assertEquals(ErrorCode.IMPORT_FILE_REQUIRED, error.getErrorCode());
        verifyNoInteractions(clientRepository, snapshotRepository, eventRepository);
    }

    @Test
    void parseRejectsUnreadableBytesWithImportFileUnreadable() {
        MockMultipartFile garbage = new MockMultipartFile("file", "not an excel file".getBytes(StandardCharsets.UTF_8));

        DomainException error =
                assertThrows(DomainException.class, () -> importService.parse(garbage, SNAPSHOT_DATE, PERIOD));

        assertEquals(ErrorCode.IMPORT_FILE_UNREADABLE, error.getErrorCode());
        verifyNoInteractions(clientRepository, snapshotRepository, eventRepository);
    }

    @Test
    void parseRejectsWorkbookWithSeveralSheetsWithSingleSheetRequired() throws Exception {
        DomainException error = assertThrows(
                DomainException.class, () -> importService.parse(severalSheetsFile(), SNAPSHOT_DATE, PERIOD));

        assertEquals(ErrorCode.IMPORT_SINGLE_SHEET_REQUIRED, error.getErrorCode());
        verifyNoInteractions(clientRepository, snapshotRepository, eventRepository);
    }

    @Test
    void parseRejectsBlankReportingPeriodWithInvalidRequestParameter() throws Exception {
        DomainException error =
                assertThrows(DomainException.class, () -> importService.parse(file(false), SNAPSHOT_DATE, "   "));

        assertEquals(ErrorCode.INVALID_REQUEST_PARAMETER, error.getErrorCode());
    }

    @Test
    void planClassifiesMatchedAndUnmatchedRowsAndInheritsTotalFromSamePeriodHistory() throws Exception {
        givenMatchedClients();
        givenFirstClientHistory();

        SnapshotImportService.SnapshotImportPlan plan = importService.plan(
                importService.parse(file(false), SNAPSHOT_DATE, PERIOD).getCommands());

        assertEquals(3, plan.rows().size());
        assertEquals(ImportRowAction.CREATE, plan.rows().get(0).action());
        assertSame(first, plan.rows().get(0).target());
        assertEquals(80, plan.rows().get(0).resolvedTotal());
        assertEquals(ImportRowAction.CREATE, plan.rows().get(1).action());
        assertSame(second, plan.rows().get(1).target());
        assertNull(plan.rows().get(1).resolvedTotal());
        assertEquals(ImportRowAction.UNMATCHED, plan.rows().get(2).action());
        assertNull(plan.rows().get(2).target());
        assertNull(plan.rows().get(2).resolvedTotal());
        verify(snapshotRepository).findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(MATCHED_IDS);
    }

    @Test
    void planPrefersFileTotalOverInheritedHistoryTotal() throws Exception {
        givenMatchedClients();
        givenFirstClientHistory();

        SnapshotImportService.SnapshotImportPlan plan = importService.plan(
                importService.parse(file(true), SNAPSHOT_DATE, PERIOD).getCommands());

        assertEquals(3419, plan.rows().get(0).resolvedTotal());
        assertEquals(2928, plan.rows().get(1).resolvedTotal());
    }

    @Test
    void applyCreatesSnapshotsWithInheritedTotalsAndImportEventsForMatchedRowsOnly() throws Exception {
        givenMatchedClients();
        givenFirstClientHistory();
        SnapshotImportService.SnapshotImportPlan plan = importService.plan(
                importService.parse(file(false), SNAPSHOT_DATE, PERIOD).getCommands());

        importService.apply(plan, 5L, author);

        verify(snapshotRepository).saveAll(savedSnapshots.capture());
        List<DocumentTransferSnapshot> persisted = savedSnapshots.getValue();
        DocumentTransferSnapshot createdFirst = persisted.get(0);
        assertNull(createdFirst.getId());
        assertEquals(first, createdFirst.getClient());
        assertEquals(PERIOD, createdFirst.getReportingPeriod());
        assertEquals(SNAPSHOT_DATE, createdFirst.getSnapshotDate());
        assertEquals(80, createdFirst.getTotalDocuments());
        assertEquals(1, createdFirst.getPreviousNotTransferred());
        assertEquals(DynamicsCategory.PERSISTENT, createdFirst.getDynamicsCategory());
        DocumentTransferSnapshot createdSecond = persisted.get(1);
        assertNull(createdSecond.getId());
        assertNull(createdSecond.getTotalDocuments());
        assertNull(createdSecond.getPreviousNotTransferred());
        assertEquals(DynamicsCategory.FIRST_OCCURRENCE, createdSecond.getDynamicsCategory());
        assertEquals(5, persisted.size());
        assertEquals(11L, persisted.get(2).getId());
        assertEquals(12L, persisted.get(3).getId());
        assertEquals(13L, persisted.get(4).getId());
        assertTrue(persisted.stream().allMatch(snapshot -> snapshot.getDynamicsCategory() != null));

        verify(eventRepository).saveAll(savedEvents.capture());
        List<ClientEvent> events = savedEvents.getValue();
        assertEquals(2, events.size());
        assertEquals(ClientEventType.IMPORT, events.get(0).getType());
        assertEquals(author, events.get(0).getAuthor());
        assertEquals(first, events.get(0).getClient());
        assertEquals(
                "Импорт срезов (загрузка №5): период «1 кв 2026», срез 2026-10-20: не передано 1 → 12",
                events.get(0).getComment());
        assertEquals(second, events.get(1).getClient());
        assertEquals(
                "Импорт срезов (загрузка №5): период «1 кв 2026», срез 2026-10-20: не передано 7",
                events.get(1).getComment());
    }

    @Test
    void applyWritesNoHistoryEventWhenNotTransferredCountUnchanged() throws Exception {
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(first));
        DocumentTransferSnapshot stored = DocumentTransferSnapshot.builder()
                .id(11L)
                .client(first)
                .reportingPeriod(PERIOD)
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .notTransferredDocuments(12)
                .build();
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(1L)))
                .thenReturn(List.of(stored));
        SnapshotImportService.SnapshotImportPlan plan = importService.plan(importService
                .parse(singleRowFile(PERIOD, "AAA11111", null, 12), SNAPSHOT_DATE, PERIOD)
                .getCommands());

        importService.apply(plan, 5L, author);

        verify(eventRepository, never()).saveAll(any());
    }

    @Test
    void applyWritesNoArrowSegmentForFirstEverImport() throws Exception {
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(first));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(1L)))
                .thenReturn(List.of());
        SnapshotImportService.SnapshotImportPlan plan = importService.plan(importService
                .parse(singleRowFile(PERIOD, "AAA11111", null, 7), SNAPSHOT_DATE, PERIOD)
                .getCommands());

        importService.apply(plan, 5L, author);

        verify(eventRepository).saveAll(savedEvents.capture());
        List<ClientEvent> events = savedEvents.getValue();
        assertEquals(1, events.size());
        assertEquals(
                "Импорт срезов (загрузка №5): период «1 кв 2026», срез 2026-10-20: не передано 7",
                events.get(0).getComment());
    }

    @Test
    void applyWritesOneEventWithSegmentsPerClientWhenImportContainsSeveralSnapshots() {
        DocumentTransferSnapshot stored = DocumentTransferSnapshot.builder()
                .id(11L)
                .client(first)
                .reportingPeriod("1 кв 2026")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .notTransferredDocuments(3)
                .build();
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(1L)))
                .thenReturn(List.of(stored));
        SnapshotCreateCommand firstCommand =
                new SnapshotCreateCommand("AAA11111", "1 кв 2026", LocalDate.of(2026, 4, 20), null, 5);
        SnapshotCreateCommand secondCommand =
                new SnapshotCreateCommand("AAA11111", "1 кв 2026", LocalDate.of(2026, 10, 20), null, 8);
        SnapshotImportService.SnapshotImportPlan plan = new SnapshotImportService.SnapshotImportPlan(List.of(
                new SnapshotImportService.SnapshotRowPlan(firstCommand, ImportRowAction.CREATE, first, null),
                new SnapshotImportService.SnapshotRowPlan(secondCommand, ImportRowAction.CREATE, first, null)));

        importService.apply(plan, 5L, author);

        verify(eventRepository).saveAll(savedEvents.capture());
        List<ClientEvent> events = savedEvents.getValue();
        assertEquals(1, events.size());
        assertEquals(first, events.get(0).getClient());
        assertEquals(
                "Импорт срезов (загрузка №5): период «1 кв 2026», срез 2026-04-20: не передано 3 → 5"
                        + "; период «1 кв 2026», срез 2026-10-20: не передано 5 → 8",
                events.get(0).getComment());
    }

    @Test
    void applyRecomputesStoredLaterSnapshotWhenEarlierPeriodImportedAfterwards() throws Exception {
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(first));
        DocumentTransferSnapshot storedLater = DocumentTransferSnapshot.builder()
                .id(21L)
                .client(first)
                .reportingPeriod("2 кв 2026")
                .snapshotDate(LocalDate.of(2026, 7, 10))
                .totalDocuments(100)
                .notTransferredDocuments(5)
                .previousNotTransferred(99)
                .dynamicsCategory(DynamicsCategory.REAPPEARED)
                .build();
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(1L)))
                .thenReturn(List.of(storedLater));
        SnapshotImportService.SnapshotImportPlan plan = importService.plan(importService
                .parse(singleRowFile("1 кв 2026", "AAA11111", null, 12), LocalDate.of(2026, 4, 20), "1 кв 2026")
                .getCommands());

        importService.apply(plan, 5L, author);

        verify(snapshotRepository).saveAll(savedSnapshots.capture());
        List<DocumentTransferSnapshot> persisted = savedSnapshots.getValue();
        assertEquals(2, persisted.size());
        DocumentTransferSnapshot created = persisted.get(0);
        assertNull(created.getId());
        assertNull(created.getTotalDocuments());
        assertNull(created.getPreviousNotTransferred());
        assertEquals(DynamicsCategory.FIRST_OCCURRENCE, created.getDynamicsCategory());
        assertSame(storedLater, persisted.get(1));
        List<DocumentTransferSnapshot> sortedHistory = List.of(created, storedLater);
        assertNull(dynamicsService.previousNotTransferred(storedLater, sortedHistory));
        assertEquals(
                dynamicsService.classifySnapshot(
                        sortedHistory, NewcomerPolicy.startInstant(first.getWorkStartDate(), first.getCreatedAt())),
                storedLater.getDynamicsCategory());
        assertEquals(DynamicsCategory.PERSISTENT, storedLater.getDynamicsCategory());
    }

    @Test
    void applyClassifiesSnapshotByWorkStartDateWhenItIsYoungerThanCreatedAt() throws Exception {
        LocalDate workStartDate = SNAPSHOT_DATE.minusMonths(2);
        Instant createdAt =
                workStartDate.minusYears(3).atStartOfDay(ZoneOffset.UTC).toInstant();
        Client newcomer = Client.builder()
                .id(3L)
                .kcrCode("DDD44444")
                .inn("1234567890")
                .organizationName("Organization 3")
                .workStartDate(workStartDate)
                .createdAt(createdAt)
                .build();
        when(clientRepository.findByKcrCodeIn(List.of("DDD44444"))).thenReturn(List.of(newcomer));
        SnapshotImportService.SnapshotImportPlan plan = importService.plan(importService
                .parse(singleRowFile(PERIOD, "DDD44444", null, 12), SNAPSHOT_DATE, PERIOD)
                .getCommands());

        importService.apply(plan, 5L, author);

        verify(snapshotRepository).saveAll(savedSnapshots.capture());
        DocumentTransferSnapshot created = savedSnapshots.getValue().get(0);
        assertEquals(DynamicsCategory.NEWCOMER_RISK, created.getDynamicsCategory());
        assertEquals(
                dynamicsService.classifySnapshot(
                        List.of(created),
                        NewcomerPolicy.startInstant(newcomer.getWorkStartDate(), newcomer.getCreatedAt())),
                created.getDynamicsCategory());
    }

    private void givenMatchedClients() {
        when(clientRepository.findByKcrCodeIn(FILE_CODES)).thenReturn(List.of(first, second));
    }

    private void givenFirstClientHistory() {
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(MATCHED_IDS))
                .thenReturn(List.of(
                        snapshot(11L, first, PERIOD, LocalDate.of(2026, 4, 10), 96),
                        snapshot(12L, first, PERIOD, LocalDate.of(2026, 7, 10), 80),
                        snapshot(13L, first, "2 кв 2026", LocalDate.of(2026, 8, 10), 999)));
    }

    private Client client(Long id, String kcrCode) {
        return Client.builder()
                .id(id)
                .kcrCode(kcrCode)
                .inn("1234567890")
                .organizationName("Organization " + id)
                .build();
    }

    private DocumentTransferSnapshot snapshot(
            Long id, Client client, String reportingPeriod, LocalDate snapshotDate, Integer totalDocuments) {
        return DocumentTransferSnapshot.builder()
                .id(id)
                .client(client)
                .reportingPeriod(reportingPeriod)
                .snapshotDate(snapshotDate)
                .totalDocuments(totalDocuments)
                .notTransferredDocuments(1)
                .build();
    }

    private MultipartFile singleRowFile(
            String period, String kcrCode, Integer totalDocuments, int notTransferredDocuments) throws Exception {
        return workbookFile(period, List.of(new SnapshotSheetRow(kcrCode, totalDocuments, notTransferredDocuments)));
    }

    private MultipartFile file(boolean withTotalColumn) throws Exception {
        return workbookFile(
                PERIOD,
                List.of(
                        new SnapshotSheetRow("AAA11111", withTotalColumn ? 3419 : null, 12),
                        new SnapshotSheetRow("BBB22222", withTotalColumn ? 2928 : null, 7),
                        new SnapshotSheetRow("CCC33333", withTotalColumn ? 3100 : null, 5)));
    }

    private MultipartFile severalSheetsFile() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String period : new String[] {"1 кв 2026", "2 кв 2026"}) {
                Sheet sheet = workbook.createSheet(period);
                Row header = sheet.createRow(1);
                header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
                header.createCell(3).setCellValue("Документов всего");
                header.createCell(4).setCellValue("Всего не отправлено документов");
                Row row = sheet.createRow(2);
                row.createCell(0).setCellValue("AAA11111");
                row.createCell(3).setCellValue(3400);
                row.createCell(4).setCellValue(12);
            }
            workbook.write(out);
            return new MockMultipartFile("file", out.toByteArray());
        }
    }

    private MultipartFile workbookFile(String period, List<SnapshotSheetRow> rows) throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(period);
            Row header = sheet.createRow(1);
            header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
            header.createCell(3).setCellValue("Документов всего");
            header.createCell(4).setCellValue("Всего не отправлено документов");
            int rowIndex = 2;
            for (SnapshotSheetRow sheetRow : rows) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(sheetRow.kcrCode());
                if (sheetRow.totalDocuments() != null) {
                    row.createCell(3).setCellValue(sheetRow.totalDocuments());
                }
                row.createCell(4).setCellValue(sheetRow.notTransferredDocuments());
            }
            workbook.write(out);
            return new MockMultipartFile("file", out.toByteArray());
        }
    }

    private record SnapshotSheetRow(String kcrCode, Integer totalDocuments, int notTransferredDocuments) {}
}

package ru.quard0r.kcrbackend.imports;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.dto.ImportRowResponse;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRow;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.model.ImportSession;
import ru.quard0r.kcrbackend.imports.model.ImportSessionStatus;
import ru.quard0r.kcrbackend.imports.model.ImportType;
import ru.quard0r.kcrbackend.imports.repository.ImportRowRepository;
import ru.quard0r.kcrbackend.imports.repository.ImportSessionFileRepository;

import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ImportRowServiceTest
{

    @Mock
    private ImportRowRepository rowRepository;

    @Mock
    private ImportSessionFileRepository fileRepository;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private ImportRowService rowService;

    @Test
    void clientPayloadRoundTripPreservesEveryFieldAndNulls()
    {
        ClientUpsertCommand full = ClientUpsertCommand.builder()
                .kcrCode("AAA11111")
                .inn("123456789012")
                .kpp("123456789")
                .organizationName("Организация")
                .internalId("INT-1")
                .clientType(ClientType.VIP)
                .kcrActive(Boolean.TRUE)
                .kcrBlocked(Boolean.FALSE)
                .tariff("Стандарт")
                .ekbTravelTime("120 минут")
                .manager("Менеджер")
                .flags(List.of("Флаг 1", "Флаг 2"))
                .contactPerson("Контакт")
                .contactPhone("+7 900 000-00-00")
                .contactEmail("mail@example.com")
                .workStartDate(LocalDate.of(2026, 2, 1))
                .build();
        ClientUpsertCommand blank = ClientUpsertCommand.builder().kcrCode("BBB22222").build();
        ClientUpsertService.ClientImportPlan plan = new ClientUpsertService.ClientImportPlan(List.of(
                new ClientUpsertService.ClientRowPlan(full, ImportRowAction.CREATE, null, null),
                new ClientUpsertService.ClientRowPlan(blank, ImportRowAction.UPDATE, client(5L), null)));

        List<ImportRow> rows = rowService.createRows(session(), plan, List.of());

        assertEquals(List.of(full, blank), rowService.readClientCommands(rows));
    }

    @Test
    void snapshotPayloadRoundTripPreservesEveryFieldAndNulls()
    {
        SnapshotCreateCommand withTotal = new SnapshotCreateCommand(
                "AAA11111", "1 кв 2026", LocalDate.of(2026, 10, 20), 3400, 12);
        SnapshotCreateCommand withoutTotal = new SnapshotCreateCommand(
                "BBB22222", "1 кв 2026", LocalDate.of(2026, 10, 20), null, 7);
        SnapshotImportService.SnapshotImportPlan plan = new SnapshotImportService.SnapshotImportPlan(List.of(
                new SnapshotImportService.SnapshotRowPlan(withTotal, ImportRowAction.CREATE, client(5L), 3400),
                new SnapshotImportService.SnapshotRowPlan(withoutTotal, ImportRowAction.UNMATCHED, null, null)));

        List<ImportRow> rows = rowService.createRows(session(), plan, List.of());

        assertEquals(List.of(withTotal, withoutTotal), rowService.readSnapshotCommands(rows));
        assertEquals(3400, rows.get(0).getResolvedTotal());
        assertNull(rows.get(1).getResolvedTotal());
    }

    @Test
    void clientPlanIsStaleWhenRowActionDiffers()
    {
        ClientUpsertCommand command = command("AAA11111");

        List<ImportRow> rows = clientRows(command, ImportRowAction.CREATE, null, null);

        assertTrue(rowService.isStale(rows, clientPlan(command, ImportRowAction.UPDATE, client(5L), null)));
    }

    @Test
    void clientPlanIsStaleWhenTargetClientIdDiffers()
    {
        ClientUpsertCommand command = command("AAA11111");

        List<ImportRow> rows = clientRows(command, ImportRowAction.UPDATE, client(5L), null);

        assertTrue(rowService.isStale(rows, clientPlan(command, ImportRowAction.UPDATE, client(6L), null)));
        assertFalse(rowService.isStale(rows, clientPlan(command, ImportRowAction.UPDATE, client(5L), null)));
    }

    @Test
    void clientPlanIsStaleWhenSkippedMessageDiffers()
    {
        ClientUpsertCommand command = command("AAA11111");

        List<ImportRow> rows = clientRows(command, ImportRowAction.SKIPPED, null, "first reason");

        assertTrue(rowService.isStale(rows, clientPlan(command, ImportRowAction.SKIPPED, null, "second reason")));
        assertFalse(rowService.isStale(rows, clientPlan(command, ImportRowAction.SKIPPED, null, "first reason")));
    }

    @Test
    void clientPlanIsStaleWhenCommandRowCountDiffers()
    {
        ClientUpsertCommand first = command("AAA11111");
        ClientUpsertCommand second = command("BBB22222");
        List<ImportRow> rows = clientRows(first, ImportRowAction.CREATE, null, null);
        ClientUpsertService.ClientImportPlan twoEntries = new ClientUpsertService.ClientImportPlan(List.of(
                new ClientUpsertService.ClientRowPlan(first, ImportRowAction.CREATE, null, null),
                new ClientUpsertService.ClientRowPlan(second, ImportRowAction.CREATE, null, null)));

        assertTrue(rowService.isStale(rows, twoEntries));
    }

    @Test
    void clientPlanIsNotStaleWhenIssueRowsPresentAndNonSkippedMessageDiffers()
    {
        ClientUpsertCommand command = command("AAA11111");
        List<ImportRow> rows = clientRows(command, ImportRowAction.UPDATE, client(5L), "leftover note");
        rows.add(ImportRow.builder()
                .session(session())
                .rowNo(2)
                .action(ImportRowAction.ISSUE)
                .sheet("Лист1")
                .excelRow(5)
                .excelColumn("Код КЦР")
                .message("KCR code is missing")
                .build());

        assertFalse(rowService.isStale(rows,
                clientPlan(command, ImportRowAction.UPDATE, client(5L), null)));
    }

    @Test
    void snapshotPlanIsStaleWhenResolvedTotalDiffers()
    {
        SnapshotCreateCommand command = snapshotCommand();
        List<ImportRow> rows = snapshotRows(command, ImportRowAction.CREATE, client(5L), 80);

        assertTrue(rowService.isStale(rows, snapshotPlan(command, ImportRowAction.CREATE, client(5L), 81)));
        assertFalse(rowService.isStale(rows, snapshotPlan(command, ImportRowAction.CREATE, client(5L), 80)));
    }

    @Test
    void snapshotPlanIsStaleWhenActionOrTargetDiffers()
    {
        SnapshotCreateCommand command = snapshotCommand();
        List<ImportRow> rows = snapshotRows(command, ImportRowAction.CREATE, client(5L), 80);

        assertTrue(rowService.isStale(rows, snapshotPlan(command, ImportRowAction.UNMATCHED, null, 80)));
        assertTrue(rowService.isStale(rows, snapshotPlan(command, ImportRowAction.CREATE, client(6L), 80)));
    }

    @Test
    void updateCountersCountsIssueAndSkippedTogether()
    {
        ImportSession session = session();
        List<ImportRow> rows = List.of(
                row(ImportRowAction.CREATE),
                row(ImportRowAction.UPDATE),
                row(ImportRowAction.UNCHANGED),
                row(ImportRowAction.UNMATCHED),
                row(ImportRowAction.SKIPPED),
                row(ImportRowAction.ISSUE));

        rowService.updateCounters(session, rows);

        assertEquals(6, session.getRowsTotal());
        assertEquals(1, session.getCreateCount());
        assertEquals(1, session.getUpdateCount());
        assertEquals(1, session.getUnchangedCount());
        assertEquals(1, session.getUnmatchedCount());
        assertEquals(2, session.getIssueCount());
    }

    @Test
    void createRowsNumberCommandsFirstThenIssuesFromOneAndSaveRowsSavesThem()
    {
        ClientUpsertCommand first = command("AAA11111");
        ClientUpsertCommand second = command("BBB22222");
        ClientUpsertService.ClientImportPlan plan = new ClientUpsertService.ClientImportPlan(List.of(
                new ClientUpsertService.ClientRowPlan(first, ImportRowAction.CREATE, null, null),
                new ClientUpsertService.ClientRowPlan(second, ImportRowAction.UPDATE, client(5L), null)));
        List<ParseIssue> issues = List.of(
                new ParseIssue("Лист1", 5, "Код КЦР", "KCR code is missing"),
                new ParseIssue("Лист1", 7, null, "Header row not found"));

        List<ImportRow> rows = rowService.createRows(session(), plan, issues);

        assertEquals(1, rows.get(0).getRowNo());
        assertEquals(2, rows.get(1).getRowNo());
        assertEquals(3, rows.get(2).getRowNo());
        assertEquals(4, rows.get(3).getRowNo());
        assertEquals(ImportRowAction.ISSUE, rows.get(2).getAction());
        assertNull(rows.get(2).getPayload());
        assertEquals("Лист1", rows.get(2).getSheet());
        assertEquals(5, rows.get(2).getExcelRow());
        assertEquals("Код КЦР", rows.get(2).getExcelColumn());
        assertEquals("KCR code is missing", rows.get(2).getMessage());
        assertEquals("Header row not found", rows.get(3).getMessage());
        rowService.saveRows(rows);
        verify(rowRepository).saveAll(rows);
    }

    @Test
    void rewriteRowReclassifiesClientRowAndClearsParseIssueAddress()
    {
        ClientUpsertCommand command = command("AAA11111");
        ImportRow issueRow = ImportRow.builder()
                .session(session())
                .rowNo(2)
                .action(ImportRowAction.ISSUE)
                .sheet("Лист1")
                .excelRow(5)
                .excelColumn("Код КЦР")
                .message("Value 'bad12345' does not look like a KCR code")
                .build();

        rowService.rewriteRow(issueRow,
                new ClientUpsertService.ClientRowPlan(command, ImportRowAction.CREATE, null, null), command);

        assertEquals(ImportRowAction.CREATE, issueRow.getAction());
        assertEquals("AAA11111", issueRow.getKcrCode());
        assertNull(issueRow.getTargetClientId());
        assertNull(issueRow.getMessage());
        assertNull(issueRow.getResolvedTotal());
        assertNull(issueRow.getSheet());
        assertNull(issueRow.getExcelRow());
        assertNull(issueRow.getExcelColumn());
        assertEquals(List.of(command), rowService.readClientCommands(List.of(issueRow)));

        rowService.rewriteRow(issueRow,
                new ClientUpsertService.ClientRowPlan(command, ImportRowAction.SKIPPED, null, "missing card"),
                command);

        assertEquals(ImportRowAction.SKIPPED, issueRow.getAction());
        assertEquals("missing card", issueRow.getMessage());
    }

    @Test
    void rewriteRowReclassifiesSnapshotRowAndClearsParseIssueAddress()
    {
        SnapshotCreateCommand command = snapshotCommand();
        ImportRow issueRow = ImportRow.builder()
                .session(session())
                .rowNo(3)
                .action(ImportRowAction.ISSUE)
                .sheet("Лист1")
                .excelRow(7)
                .excelColumn("Всего не отправлено документов")
                .message("Value 'много' is not a whole number")
                .resolvedTotal(99)
                .build();

        rowService.rewriteRow(issueRow,
                new SnapshotImportService.SnapshotRowPlan(command, ImportRowAction.CREATE, client(5L), 7), command);

        assertEquals(ImportRowAction.CREATE, issueRow.getAction());
        assertEquals("AAA11111", issueRow.getKcrCode());
        assertEquals(5L, issueRow.getTargetClientId().longValue());
        assertEquals(7, issueRow.getResolvedTotal());
        assertNull(issueRow.getMessage());
        assertNull(issueRow.getSheet());
        assertNull(issueRow.getExcelRow());
        assertNull(issueRow.getExcelColumn());
        assertEquals(List.of(command), rowService.readSnapshotCommands(List.of(issueRow)));
    }

    @Test
    void toResponsesExposeRowIdAndStoredCommands()
    {
        ClientUpsertCommand clientCommand = command("AAA11111");
        SnapshotCreateCommand snapshotCommand = snapshotCommand();
        ImportRow clientRow = ImportRow.builder()
                .id(11L)
                .session(session())
                .rowNo(1)
                .action(ImportRowAction.CREATE)
                .build();
        rowService.rewriteRow(clientRow,
                new ClientUpsertService.ClientRowPlan(clientCommand, ImportRowAction.CREATE, null, null),
                clientCommand);
        ImportRow snapshotRow = ImportRow.builder()
                .id(12L)
                .session(session())
                .rowNo(2)
                .action(ImportRowAction.UNMATCHED)
                .build();
        rowService.rewriteRow(snapshotRow,
                new SnapshotImportService.SnapshotRowPlan(snapshotCommand, ImportRowAction.UNMATCHED, null, null),
                snapshotCommand);
        ImportRow issueRow = ImportRow.builder()
                .id(13L)
                .session(session())
                .rowNo(3)
                .action(ImportRowAction.ISSUE)
                .sheet("Лист1")
                .message("KCR code is missing")
                .build();

        List<ImportRowResponse> clientResponses =
                rowService.toResponses(List.of(clientRow, issueRow), ImportType.CLIENTS);
        List<ImportRowResponse> snapshotResponses =
                rowService.toResponses(List.of(snapshotRow, issueRow), ImportType.SNAPSHOTS);

        assertEquals(11L, clientResponses.get(0).id().longValue());
        assertEquals(clientCommand, clientResponses.get(0).clientCommand());
        assertNull(clientResponses.get(0).snapshotCommand());
        assertEquals(13L, clientResponses.get(1).id().longValue());
        assertNull(clientResponses.get(1).clientCommand());
        assertNull(clientResponses.get(1).snapshotCommand());
        assertEquals(12L, snapshotResponses.get(0).id().longValue());
        assertEquals(snapshotCommand, snapshotResponses.get(0).snapshotCommand());
        assertNull(snapshotResponses.get(0).clientCommand());
        assertEquals(13L, snapshotResponses.get(1).id().longValue());
        assertNull(snapshotResponses.get(1).clientCommand());
        assertNull(snapshotResponses.get(1).snapshotCommand());
    }

    private List<ImportRow> clientRows(ClientUpsertCommand command, ImportRowAction action,
                                       Client target, String message)
    {
        return rowService.createRows(session(), clientPlan(command, action, target, message), List.of());
    }

    private ClientUpsertService.ClientImportPlan clientPlan(ClientUpsertCommand command, ImportRowAction action,
                                                            Client target, String message)
    {
        return new ClientUpsertService.ClientImportPlan(
                List.of(new ClientUpsertService.ClientRowPlan(command, action, target, message)));
    }

    private List<ImportRow> snapshotRows(SnapshotCreateCommand command, ImportRowAction action,
                                         Client target, Integer resolvedTotal)
    {
        return rowService.createRows(session(), snapshotPlan(command, action, target, resolvedTotal), List.of());
    }

    private SnapshotImportService.SnapshotImportPlan snapshotPlan(SnapshotCreateCommand command,
                                                                  ImportRowAction action, Client target,
                                                                  Integer resolvedTotal)
    {
        return new SnapshotImportService.SnapshotImportPlan(
                List.of(new SnapshotImportService.SnapshotRowPlan(command, action, target, resolvedTotal)));
    }

    private ClientUpsertCommand command(String kcrCode)
    {
        return ClientUpsertCommand.builder()
                .kcrCode(kcrCode)
                .inn("123456789012")
                .organizationName("Организация")
                .build();
    }

    private SnapshotCreateCommand snapshotCommand()
    {
        return new SnapshotCreateCommand("AAA11111", "1 кв 2026", LocalDate.of(2026, 10, 20), null, 12);
    }

    private Client client(Long id)
    {
        return Client.builder()
                .id(id)
                .kcrCode("AAA11111")
                .inn("123456789012")
                .organizationName("Организация")
                .build();
    }

    private ImportRow row(ImportRowAction action)
    {
        return ImportRow.builder()
                .session(session())
                .action(action)
                .build();
    }

    private ImportSession session()
    {
        return ImportSession.builder()
                .id(1L)
                .importType(ImportType.CLIENTS)
                .status(ImportSessionStatus.PREVIEWED)
                .build();
    }
}

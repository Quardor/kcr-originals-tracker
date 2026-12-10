package ru.quard0r.kcrbackend.imports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.parser.ParseIssue;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;
import ru.quard0r.kcrbackend.imports.parser.SnapshotExcelParser;

class SnapshotExcelParserTest {

    private final SnapshotExcelParser parser = new SnapshotExcelParser();
    private final LocalDate snapshotDate = LocalDate.of(2026, 10, 20);

    @Test
    void parsesTheOnlySheetOfTheFile() throws IOException {
        ParseResult<SnapshotCreateCommand> result =
                parser.parse(new ByteArrayInputStream(snapshotWorkbook()), snapshotDate, "1 кв 2026");

        assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
        assertEquals(2, result.getCommands().size());
        assertTrue(result.getSkippedSheets().isEmpty());

        SnapshotCreateCommand first = result.getCommands().get(0);
        assertEquals("BTT76330", first.kcrCode());
        assertEquals("1 кв 2026", first.reportingPeriod());
        assertEquals(snapshotDate, first.snapshotDate());
        assertEquals(96, first.totalDocuments());
        assertEquals(25, first.notTransferredDocuments());
    }

    @Test
    void takesReportingPeriodFromRequestNotFromSheetName() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Произвольный лист");
            header(sheet);
            row(sheet, 2, "BTT76330", 96, 25);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "  1 кв 2026  ");

            assertEquals(1, result.getCommands().size());
            assertEquals("1 кв 2026", result.getCommands().get(0).reportingPeriod());
        }
    }

    @Test
    void reportsEverySheetAsSkippedWhenWorkbookHasSeveralSheets() throws IOException {
        ParseResult<SnapshotCreateCommand> result =
                parser.parse(new ByteArrayInputStream(severalSheetsWorkbook()), snapshotDate, "1 кв 2026");

        assertEquals(0, result.getCommands().size());
        assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
        assertEquals(List.of("1 кв 2026", "2 кв 2026", "3 кв 2026"), result.getSkippedSheets());
    }

    @Test
    void reportsDuplicatesWithinTheSheet() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "ISE83063", 100, 10);
            row(sheet, 3, "ISE83063", 100, 12);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(0, result.getCommands().size());
            assertEquals(2, result.getIssues().size());
            assertEquals("1 кв 2026", result.getIssues().get(0).sheet());
            assertEquals(3, result.getIssues().get(0).row());
            assertEquals(4, result.getIssues().get(1).row());
        }
    }

    @Test
    void validatesCounters() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "BTT76330", 100, 101);
            row(sheet, 3, "ORJ23818", -5, 10);
            row(sheet, 4, "NWX51516", 12.5, 3);
            row(sheet, 5, "MJS85487", 50, null);
            row(sheet, 6, "DEP62740", 60, 4);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(1, result.getCommands().size());
            assertEquals("DEP62740", result.getCommands().get(0).kcrCode());
            assertEquals(4, result.getIssues().size());
            assertTrue(result.getIssues().get(0).message().contains("exceed total documents"));
            assertTrue(result.getIssues().get(1).message().contains("must not be negative"));
            assertTrue(result.getIssues().get(2).message().contains("not a whole number"));
            assertTrue(result.getIssues().get(3).message().contains("missing"));
        }
    }

    @Test
    void allowsMissingTotalColumn() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            Row header = sheet.createRow(1);
            header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
            header.createCell(4).setCellValue("Всего не отправлено документов");
            Row data = sheet.createRow(2);
            data.createCell(0).setCellValue("BTT76330");
            data.createCell(4).setCellValue(25);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertTrue(result.getIssues().isEmpty(), () -> result.getIssues().toString());
            assertEquals(1, result.getCommands().size());
            assertNull(result.getCommands().get(0).totalDocuments());
            assertEquals(25, result.getCommands().get(0).notTransferredDocuments());
        }
    }

    @Test
    void reportsSheetWithoutCounterColumn() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet broken = workbook.createSheet("1 кв 2026");
            Row brokenHeader = broken.createRow(1);
            brokenHeader.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
            Row brokenData = broken.createRow(2);
            brokenData.createCell(0).setCellValue("BTT76330");
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(0, result.getCommands().size());
            assertEquals(1, result.getIssues().size());
            assertEquals("1 кв 2026", result.getIssues().get(0).sheet());
            assertNull(result.getIssues().get(0).row());
            assertTrue(result.getIssues().get(0).message().contains("not found"));
        }
    }

    @Test
    void reportsMissingAndMalformedCodes() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "#N/A", 100, 10);
            row(sheet, 3, "не код", 100, 10);
            row(sheet, 4, "BTT76330", 100, 10);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(1, result.getCommands().size());
            assertEquals(2, result.getIssues().size());
            assertTrue(result.getIssues().get(0).message().contains("missing"));
            assertTrue(result.getIssues().get(1).message().contains("does not look like a KCR code"));
        }
    }

    @Test
    void requiresSnapshotDate() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "BTT76330", 100, 10);
            workbook.write(out);

            assertThrows(
                    NullPointerException.class,
                    () -> parser.parse(new ByteArrayInputStream(out.toByteArray()), null, "1 кв 2026"));
        }
    }

    @Test
    void requiresReportingPeriod() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "BTT76330", 100, 10);
            workbook.write(out);

            assertThrows(
                    NullPointerException.class,
                    () -> parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, null));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "  "));
        }
    }

    @Test
    void keepsRowValuesInIssueWhenCounterIsInvalid() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            Row data = sheet.createRow(2);
            data.createCell(0).setCellValue("AAA11111");
            data.createCell(3).setCellValue(100);
            data.createCell(4).setCellValue("abc");
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertTrue(result.getCommands().isEmpty());
            assertEquals(1, result.getIssues().size());
            SnapshotCreateCommand partial =
                    (SnapshotCreateCommand) result.getIssues().get(0).partialCommand();
            assertEquals("AAA11111", partial.kcrCode());
            assertEquals("1 кв 2026", partial.reportingPeriod());
            assertEquals(snapshotDate, partial.snapshotDate());
            assertEquals(100, partial.totalDocuments());
            assertNull(partial.notTransferredDocuments());
            assertEquals(
                    Map.of("notTransferredDocuments", "abc"),
                    result.getIssues().get(0).problemFields());
        }
    }

    @Test
    void nullsOnlyTheRejectedCounter() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "AAA11111", 100, -5);
            row(sheet, 3, "BBB22222", 100, null);
            row(sheet, 4, "CCC33333", 50, 60);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(3, result.getIssues().size());
            SnapshotCreateCommand negative =
                    (SnapshotCreateCommand) result.getIssues().get(0).partialCommand();
            assertNull(negative.notTransferredDocuments());
            assertEquals(100, negative.totalDocuments());
            SnapshotCreateCommand missing =
                    (SnapshotCreateCommand) result.getIssues().get(1).partialCommand();
            assertNull(missing.notTransferredDocuments());
            assertEquals(100, missing.totalDocuments());
            SnapshotCreateCommand exceeding =
                    (SnapshotCreateCommand) result.getIssues().get(2).partialCommand();
            assertEquals(50, exceeding.totalDocuments());
            assertEquals(60, exceeding.notTransferredDocuments());
            assertEquals(
                    Map.of("notTransferredDocuments", "-5"),
                    result.getIssues().get(0).problemFields());
            assertEquals(
                    Map.of("notTransferredDocuments", ""),
                    result.getIssues().get(1).problemFields());
            assertEquals(
                    Map.of("totalDocuments", "50", "notTransferredDocuments", "60"),
                    result.getIssues().get(2).problemFields());
        }
    }

    @Test
    void duplicateCodeIssuesCarryFullCommands() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "ISE83063", 100, 10);
            row(sheet, 3, "ISE83063", 100, 12);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertEquals(0, result.getCommands().size());
            assertEquals(2, result.getIssues().size());
            SnapshotCreateCommand first =
                    (SnapshotCreateCommand) result.getIssues().get(0).partialCommand();
            SnapshotCreateCommand second =
                    (SnapshotCreateCommand) result.getIssues().get(1).partialCommand();
            assertEquals("ISE83063", first.kcrCode());
            assertEquals(10, first.notTransferredDocuments());
            assertEquals("ISE83063", second.kcrCode());
            assertEquals(12, second.notTransferredDocuments());
            assertEquals(
                    Map.of("kcrCode", "ISE83063"), result.getIssues().get(0).problemFields());
            assertEquals(
                    Map.of("kcrCode", "ISE83063"), result.getIssues().get(1).problemFields());
        }
    }

    @Test
    void listsEveryRejectedFieldOfTheRow() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            Row data = sheet.createRow(2);
            data.createCell(0).setCellValue("не код");
            data.createCell(3).setCellValue("abc");
            data.createCell(4).setCellValue(25);
            workbook.write(out);

            ParseResult<SnapshotCreateCommand> result =
                    parser.parse(new ByteArrayInputStream(out.toByteArray()), snapshotDate, "1 кв 2026");

            assertTrue(result.getCommands().isEmpty());
            assertEquals(2, result.getIssues().size());
            for (ParseIssue issue : result.getIssues()) {
                assertEquals(Map.of("kcrCode", "не код", "totalDocuments", "abc"), issue.problemFields());
            }
        }
    }

    private byte[] snapshotWorkbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("1 кв 2026");
            header(sheet);
            row(sheet, 2, "BTT76330", 96, 25);
            row(sheet, 3, "ORJ23818", 450, 88);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] severalSheetsWorkbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet first = workbook.createSheet("1 кв 2026");
            header(first);
            row(first, 2, "BTT76330", 96, 25);
            row(first, 3, "ORJ23818", 450, 88);
            Sheet second = workbook.createSheet("2 кв 2026");
            header(second);
            row(second, 2, "NWX51516", 78, 0);
            Sheet empty = workbook.createSheet("3 кв 2026");
            empty.createRow(0);
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private void header(Sheet sheet) {
        sheet.createRow(0);
        Row header = sheet.createRow(1);
        header.createCell(0).setCellValue("Уникальны обезличинный идентификатор");
        header.createCell(1).setCellValue("код СЦ");
        header.createCell(2).setCellValue("название СЦ");
        header.createCell(3).setCellValue("документов всего");
        header.createCell(4).setCellValue("Всего не отправлено документов");
    }

    private void row(Sheet sheet, int rowIndex, String code, double total, Integer notTransferred) {
        Row row = sheet.createRow(rowIndex);
        row.createCell(0).setCellValue(code);
        row.createCell(3).setCellValue(total);
        if (notTransferred != null) {
            row.createCell(4).setCellValue(notTransferred);
        }
    }
}

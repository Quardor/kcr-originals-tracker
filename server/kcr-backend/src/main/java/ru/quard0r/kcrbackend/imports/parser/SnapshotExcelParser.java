package ru.quard0r.kcrbackend.imports.parser;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;

public class SnapshotExcelParser {

    private static final Set<String> ALL_ALIASES = Arrays.stream(Field.values())
            .flatMap(field -> field.aliases.stream())
            .collect(Collectors.toUnmodifiableSet());

    public ParseResult<SnapshotCreateCommand> parse(
            InputStream inputStream, LocalDate snapshotDate, String reportingPeriod) throws IOException {
        Objects.requireNonNull(snapshotDate, "snapshotDate must not be null");
        Objects.requireNonNull(reportingPeriod, "reportingPeriod must not be null");
        if (reportingPeriod.isBlank()) {
            throw new IllegalArgumentException("reportingPeriod must not be blank");
        }
        String canonicalPeriod = reportingPeriod.strip();
        List<RowCommand> rowCommands = new ArrayList<>();
        List<ParseIssue> issues = new ArrayList<>();
        List<String> skippedSheets = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(inputStream)) {
            if (workbook.getNumberOfSheets() == 1) {
                Sheet sheet = workbook.getSheetAt(0);
                parseSheet(sheet, canonicalPeriod, snapshotDate, rowCommands, issues);
            } else {
                for (Sheet sheet : workbook) {
                    skippedSheets.add(sheet.getSheetName());
                }
            }
        }
        excludeDuplicateCodes(rowCommands, issues);
        List<SnapshotCreateCommand> commands =
                rowCommands.stream().map(RowCommand::command).toList();
        if (commands.isEmpty() && issues.isEmpty() && skippedSheets.isEmpty()) {
            issues.add(new ParseIssue(null, null, null, "No data rows found"));
        }
        return new ParseResult<>(commands, issues, skippedSheets);
    }

    private void parseSheet(
            Sheet sheet,
            String reportingPeriod,
            LocalDate snapshotDate,
            List<RowCommand> rowCommands,
            List<ParseIssue> issues) {
        String sheetName = sheet.getSheetName();
        int headerIndex = ExcelCells.findHeaderRow(sheet, ALL_ALIASES);
        if (headerIndex == -1) {
            if (ExcelCells.hasData(sheet)) {
                issues.add(new ParseIssue(sheetName, null, null, "Header row not found"));
            }
            return;
        }
        int codeColumn = ExcelCells.locateCodeColumn(sheet, headerIndex);
        Map<Field, ColumnBinding> columns = resolveColumns(sheet, headerIndex);
        if (codeColumn == -1 || !columns.containsKey(Field.NOT_TRANSFERRED)) {
            String missing = codeColumn == -1
                    ? "KCR code column not found"
                    : "Column '%s' not found".formatted(String.join("'/'", Field.NOT_TRANSFERRED.aliases));
            issues.add(new ParseIssue(sheetName, null, null, missing));
            return;
        }
        String codeTitle = columnTitle(sheet, headerIndex, codeColumn);

        for (int i = headerIndex + 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row != null) {
                parseRow(
                        sheetName,
                        row,
                        codeColumn,
                        codeTitle,
                        columns,
                        reportingPeriod,
                        snapshotDate,
                        rowCommands,
                        issues);
            }
        }
    }

    private void parseRow(
            String sheetName,
            Row row,
            int codeColumn,
            String codeTitle,
            Map<Field, ColumnBinding> columns,
            String reportingPeriod,
            LocalDate snapshotDate,
            List<RowCommand> rows,
            List<ParseIssue> issues) {
        if (ExcelCells.isBlankRow(row)) {
            return;
        }
        int rowNumber = row.getRowNum() + 1;
        List<ParseIssue> rowIssues = new ArrayList<>();
        Map<String, String> problemFields = new LinkedHashMap<>();

        String kcrCode = null;
        String code = ExcelCells.text(row.getCell(codeColumn));
        if (code == null) {
            rowIssues.add(new ParseIssue(sheetName, rowNumber, codeTitle, "KCR code is missing"));
            problemFields.put("kcrCode", "");
        } else if (!ExcelCells.matchesKcrCode(code)) {
            rowIssues.add(new ParseIssue(
                    sheetName, rowNumber, codeTitle, "Value '%s' does not look like a KCR code".formatted(code)));
            problemFields.put("kcrCode", code);
        } else {
            kcrCode = code.toUpperCase(Locale.ROOT);
        }

        Integer totalDocuments = readCounter(
                sheetName,
                rowNumber,
                row,
                columns,
                Field.TOTAL_DOCUMENTS,
                "totalDocuments",
                false,
                rowIssues,
                problemFields);
        Integer notTransferredDocuments = readCounter(
                sheetName,
                rowNumber,
                row,
                columns,
                Field.NOT_TRANSFERRED,
                "notTransferredDocuments",
                true,
                rowIssues,
                problemFields);
        if (totalDocuments != null
                && notTransferredDocuments != null
                && totalDocuments >= 0
                && notTransferredDocuments >= 0
                && notTransferredDocuments > totalDocuments) {
            rowIssues.add(new ParseIssue(
                    sheetName,
                    rowNumber,
                    title(columns, Field.NOT_TRANSFERRED),
                    "Not transferred documents (%d) exceed total documents (%d)"
                            .formatted(notTransferredDocuments, totalDocuments)));
            problemFields.put("totalDocuments", String.valueOf(totalDocuments));
            problemFields.put("notTransferredDocuments", String.valueOf(notTransferredDocuments));
        }

        SnapshotCreateCommand command = new SnapshotCreateCommand(
                kcrCode, reportingPeriod, snapshotDate, totalDocuments, notTransferredDocuments);
        if (rowIssues.isEmpty()) {
            rows.add(new RowCommand(sheetName, rowNumber, command));
        } else {
            for (ParseIssue issue : rowIssues) {
                issues.add(new ParseIssue(
                        issue.sheet(), issue.row(), issue.column(), issue.message(), command, problemFields));
            }
        }
    }

    private Integer readCounter(
            String sheetName,
            int rowNumber,
            Row row,
            Map<Field, ColumnBinding> columns,
            Field field,
            String fieldName,
            boolean required,
            List<ParseIssue> rowIssues,
            Map<String, String> problemFields) {
        String value = text(row, columns, field);
        if (value == null) {
            if (required) {
                rowIssues.add(new ParseIssue(sheetName, rowNumber, title(columns, field), "Value is missing"));
                problemFields.put(fieldName, "");
            }
            return null;
        }
        Integer number = ExcelCells.toWholeNumber(value);
        if (number == null) {
            rowIssues.add(new ParseIssue(
                    sheetName, rowNumber, title(columns, field), "Value '%s' is not a whole number".formatted(value)));
            problemFields.put(fieldName, value);
            return null;
        }
        if (number < 0) {
            rowIssues.add(new ParseIssue(sheetName, rowNumber, title(columns, field), "Value must not be negative"));
            problemFields.put(fieldName, value);
            return null;
        }
        return number;
    }

    private void excludeDuplicateCodes(List<RowCommand> rows, List<ParseIssue> issues) {
        Map<String, List<RowCommand>> byCode = rows.stream()
                .collect(
                        Collectors.groupingBy(rowCommand -> rowCommand.command().kcrCode()));
        List<RowCommand> duplicates = new ArrayList<>();
        for (List<RowCommand> group : byCode.values()) {
            if (group.size() == 1) {
                continue;
            }
            for (RowCommand rowCommand : group) {
                String otherRows = group.stream()
                        .filter(other -> other != rowCommand)
                        .map(other -> other.sheetName().equals(rowCommand.sheetName())
                                ? "row " + other.rowNumber()
                                : "'%s' row %d".formatted(other.sheetName(), other.rowNumber()))
                        .collect(Collectors.joining(", "));
                issues.add(new ParseIssue(
                        rowCommand.sheetName(),
                        rowCommand.rowNumber(),
                        null,
                        "Duplicate KCR code, also present in %s".formatted(otherRows),
                        rowCommand.command(),
                        Map.of("kcrCode", rowCommand.command().kcrCode())));
            }
            duplicates.addAll(group);
        }
        rows.removeAll(duplicates);
    }

    private Map<Field, ColumnBinding> resolveColumns(Sheet sheet, int headerIndex) {
        Row header = sheet.getRow(headerIndex);
        Map<Field, ColumnBinding> columns = new EnumMap<>(Field.class);
        for (Cell cell : header) {
            String normalized = ExcelCells.normalizeHeader(ExcelCells.text(cell));
            if (normalized == null) {
                continue;
            }
            for (Field field : Field.values()) {
                if (!columns.containsKey(field) && field.aliases.contains(normalized)) {
                    columns.put(field, new ColumnBinding(cell.getColumnIndex(), ExcelCells.text(cell)));
                    break;
                }
            }
        }
        return columns;
    }

    private String columnTitle(Sheet sheet, int headerIndex, int columnIndex) {
        Row header = sheet.getRow(headerIndex);
        String title = header == null ? null : ExcelCells.text(header.getCell(columnIndex));
        return title != null ? title : ExcelCells.columnLetter(columnIndex);
    }

    private String text(Row row, Map<Field, ColumnBinding> columns, Field field) {
        ColumnBinding binding = columns.get(field);
        return binding == null ? null : ExcelCells.text(row.getCell(binding.index()));
    }

    private String title(Map<Field, ColumnBinding> columns, Field field) {
        ColumnBinding binding = columns.get(field);
        return binding == null ? field.name() : binding.title();
    }

    private record ColumnBinding(int index, String title) {}

    private record RowCommand(String sheetName, int rowNumber, SnapshotCreateCommand command) {}

    private enum Field {
        KCR_CODE(ExcelCells.KCR_CODE_ALIASES),
        TOTAL_DOCUMENTS("документов всего", "всего документов", "всего документов по клиенту"),
        NOT_TRANSFERRED(
                "всего не отправлено документов",
                "всего не отправлено",
                "не отправлено документов",
                "всего не передано документов",
                "не передано документов",
                "непередано документов",
                "не передано");

        final List<String> aliases;

        Field(String... aliases) {
            this.aliases = List.of(aliases);
        }

        Field(List<String> aliases) {
            this.aliases = aliases;
        }
    }
}

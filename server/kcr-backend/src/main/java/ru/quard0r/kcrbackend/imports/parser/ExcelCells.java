package ru.quard0r.kcrbackend.imports.parser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import ru.quard0r.kcrbackend.common.validation.KcrCodeValidator;

final class ExcelCells {

    static final List<String> KCR_CODE_ALIASES = List.of(
            "код кцр",
            "код kcr",
            "уникальны обезличинный идентификатор",
            "уникальный обезличенный идентификатор",
            "уникальный идентификатор");

    private static final Pattern KCR_CODE_PATTERN = Pattern.compile(KcrCodeValidator.REGEX, Pattern.CASE_INSENSITIVE);

    private static final Set<String> ERROR_ARTIFACTS =
            Set.of("#N/A", "#REF!", "#VALUE!", "#DIV/0!", "#NAME?", "#NULL!", "#NUM!");

    private static final int HEADER_SCAN_ROWS = 10;
    private static final int CODE_COLUMN_SAMPLE_ROWS = 200;
    private static final int CODE_COLUMN_MIN_SAMPLE = 5;
    private static final double CODE_COLUMN_MATCH_RATE = 0.9;

    private static final List<DateTimeFormatter> DATE_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ISO_LOCAL_DATE);

    private ExcelCells() {}

    static String normalizeHeader(String value) {
        if (value == null) {
            return null;
        }
        String normalized =
                value.strip().toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("\\s+", " ");
        return normalized.isEmpty() ? null : normalized;
    }

    static String text(SheetCell cell) {
        if (cell == null) {
            return null;
        }
        String raw = switch (cell.kind()) {
            case STRING -> cell.stringValue();
            case NUMERIC -> numericText(cell.numericValue());
            case BOOLEAN -> Boolean.toString(cell.booleanValue());
            default -> null;
        };
        if (raw == null) {
            return null;
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty() || ERROR_ARTIFACTS.contains(trimmed.toUpperCase(Locale.ROOT))) {
            return null;
        }
        return trimmed;
    }

    static Integer toWholeNumber(String value) {
        if (value == null) {
            return null;
        }
        try {
            BigDecimal decimal = new BigDecimal(value);
            if (decimal.stripTrailingZeros().scale() > 0) {
                return null;
            }
            return decimal.intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    static boolean matchesKcrCode(String value) {
        return value != null && KCR_CODE_PATTERN.matcher(value).matches();
    }

    static LocalDate localDate(SheetModel sheet, SheetRow row, int columnIndex) {
        SheetCell cell = row.cell(columnIndex);
        if (cell == null) {
            return null;
        }
        if (cell.kind() == CellKind.NUMERIC && isCellDateFormatted(sheet, cell)) {
            return DateUtil.getLocalDateTime(cell.numericValue(), sheet.isDate1904())
                    .toLocalDate();
        }
        String text = text(cell);
        if (text == null) {
            return null;
        }
        for (DateTimeFormatter formatter : DATE_FORMATTERS) {
            LocalDate date = parseDate(text, formatter);
            if (date != null) {
                return date;
            }
        }
        return null;
    }

    private static boolean isCellDateFormatted(SheetModel sheet, SheetCell cell) {
        if (!DateUtil.isValidExcelDate(cell.numericValue())) {
            return false;
        }
        StyleFormat format = sheet.cellStyleFormat(cell);
        return format != null && DateUtil.isADateFormat(format.dataFormat(), format.dataFormatString());
    }

    private static LocalDate parseDate(String text, DateTimeFormatter formatter) {
        try {
            return LocalDate.parse(text, formatter);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String numericText(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value) && Math.abs(value) <= 1e15) {
            return String.valueOf((long) value);
        }
        return BigDecimal.valueOf(value).toPlainString();
    }

    static String columnLetter(int columnIndex) {
        return CellReference.convertNumToColString(columnIndex);
    }

    static int findHeaderRow(SheetModel sheet, Set<String> allAliases) {
        int lastRow = Math.min(sheet.lastRowNum(), HEADER_SCAN_ROWS - 1);
        int fallback = -1;
        for (int i = 0; i <= lastRow; i++) {
            SheetRow row = sheet.row(i);
            if (row == null) {
                continue;
            }
            int aliasHits = 0;
            int filled = 0;
            for (SheetCell cell : row) {
                String value = text(cell);
                if (value == null) {
                    continue;
                }
                filled++;
                if (allAliases.contains(normalizeHeader(value))) {
                    aliasHits++;
                }
            }
            if (aliasHits >= 1) {
                return i;
            }
            if (fallback == -1 && filled >= 3) {
                fallback = i;
            }
        }
        return fallback;
    }

    static boolean isBlankRow(SheetRow row) {
        if (row == null) {
            return true;
        }
        for (SheetCell cell : row) {
            switch (cell.kind()) {
                case BLANK -> {}
                case STRING -> {
                    if (!cell.stringValue().isBlank()) {
                        return false;
                    }
                }
                default -> {
                    return false;
                }
            }
        }
        return true;
    }

    static boolean hasData(SheetModel sheet) {
        int lastRow = Math.min(sheet.lastRowNum(), HEADER_SCAN_ROWS + CODE_COLUMN_SAMPLE_ROWS);
        for (int i = 0; i <= lastRow; i++) {
            SheetRow row = sheet.row(i);
            if (row == null) {
                continue;
            }
            for (SheetCell cell : row) {
                if (text(cell) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    static int locateCodeColumn(SheetModel sheet, int headerRowIndex) {
        List<Integer> aliasedColumns = aliasedColumns(sheet, headerRowIndex, KCR_CODE_ALIASES);
        Map<Integer, Integer> codeMatches = new HashMap<>();
        Map<Integer, Integer> filled = new HashMap<>();
        int lastRow = Math.min(sheet.lastRowNum(), headerRowIndex + CODE_COLUMN_SAMPLE_ROWS);
        for (int i = headerRowIndex + 1; i <= lastRow; i++) {
            SheetRow row = sheet.row(i);
            if (row == null) {
                continue;
            }
            for (SheetCell cell : row) {
                String value = text(cell);
                if (value == null) {
                    continue;
                }
                filled.merge(cell.columnIndex(), 1, Integer::sum);
                if (matchesKcrCode(value)) {
                    codeMatches.merge(cell.columnIndex(), 1, Integer::sum);
                }
            }
        }
        int best = -1;
        for (int column : aliasedColumns) {
            if (filled.getOrDefault(column, 0) == 0) {
                continue;
            }
            if (best == -1 || codeMatches.getOrDefault(column, 0) > codeMatches.getOrDefault(best, 0)) {
                best = column;
            }
        }
        if (best == -1) {
            for (var entry : codeMatches.entrySet()) {
                int column = entry.getKey();
                if (aliasedColumns.contains(column)) {
                    continue;
                }
                int matches = entry.getValue();
                int total = filled.getOrDefault(column, 0);
                if (matches >= CODE_COLUMN_MIN_SAMPLE
                        && (double) matches / total >= CODE_COLUMN_MATCH_RATE
                        && (best == -1 || matches > codeMatches.get(best))) {
                    best = column;
                }
            }
        }
        return best;
    }

    static List<Integer> aliasedColumns(SheetModel sheet, int headerRowIndex, List<String> aliases) {
        SheetRow header = sheet.row(headerRowIndex);
        if (header == null) {
            return List.of();
        }
        List<Integer> columns = new ArrayList<>();
        for (SheetCell cell : header) {
            String normalized = normalizeHeader(text(cell));
            if (normalized != null && aliases.contains(normalized)) {
                columns.add(cell.columnIndex());
            }
        }
        return List.copyOf(columns);
    }
}

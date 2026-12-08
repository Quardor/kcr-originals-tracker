package ru.quard0r.kcrbackend.imports.parser;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellReference;
import ru.quard0r.kcrbackend.common.validation.KcrCodeValidator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.StreamSupport;

final class ExcelCells {

    static final List<String> KCR_CODE_ALIASES = List.of(
            "код кцр", "код kcr",
            "уникальны обезличинный идентификатор", "уникальный обезличенный идентификатор",
            "уникальный идентификатор");

    private static final Pattern KCR_CODE_PATTERN =
            Pattern.compile(KcrCodeValidator.REGEX, Pattern.CASE_INSENSITIVE);

    private static final Set<String> ERROR_ARTIFACTS = Set.of(
            "#N/A", "#REF!", "#VALUE!", "#DIV/0!", "#NAME?", "#NULL!", "#NUM!");

    private static final int HEADER_SCAN_ROWS = 10;
    private static final int CODE_COLUMN_SAMPLE_ROWS = 200;
    private static final int CODE_COLUMN_MIN_SAMPLE = 5;
    private static final double CODE_COLUMN_MATCH_RATE = 0.9;

    private static final List<DateTimeFormatter> DATE_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ISO_LOCAL_DATE);

    private ExcelCells() {
    }

    static String normalizeHeader(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.strip().toLowerCase(Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("\\s+", " ");
        return normalized.isEmpty() ? null : normalized;
    }

    static String text(Cell cell) {
        if (cell == null) {
            return null;
        }
        String raw = switch (cachedType(cell)) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> numericText(cell.getNumericCellValue());
            case BOOLEAN -> Boolean.toString(cell.getBooleanCellValue());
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

    private static CellType cachedType(Cell cell) {
        CellType type = cell.getCellType();
        return type == CellType.FORMULA ? cell.getCachedFormulaResultType() : type;
    }

    private static String numericText(double value) {
        if (value == Math.rint(value) && !Double.isInfinite(value) && Math.abs(value) <= 1e15) {
            return String.valueOf((long) value);
        }
        return BigDecimal.valueOf(value).toPlainString();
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

    static LocalDate localDate(Cell cell) {
        if (cell == null) {
            return null;
        }
        if (cachedType(cell) == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
            return cell.getLocalDateTimeCellValue().toLocalDate();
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

    private static LocalDate parseDate(String text, DateTimeFormatter formatter) {
        try {
            return LocalDate.parse(text, formatter);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    static String columnLetter(int columnIndex) {
        return CellReference.convertNumToColString(columnIndex);
    }

    static int findHeaderRow(Sheet sheet, Set<String> allAliases) {
        int lastRow = Math.min(sheet.getLastRowNum(), HEADER_SCAN_ROWS - 1);
        int fallback = -1;
        for (int i = 0; i <= lastRow; i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            int aliasHits = 0;
            int filled = 0;
            for (Cell cell : row) {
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

    static boolean isBlankRow(Row row) {
        if (row == null) {
            return true;
        }
        for (Cell cell : row) {
            switch (cachedType(cell)) {
                case BLANK -> {
                }
                case STRING -> {
                    if (!cell.getStringCellValue().isBlank()) {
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

    static boolean hasData(Sheet sheet) {
        int lastRow = Math.min(sheet.getLastRowNum(), HEADER_SCAN_ROWS + CODE_COLUMN_SAMPLE_ROWS);
        for (int i = 0; i <= lastRow; i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            for (Cell cell : row) {
                if (text(cell) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    static int locateCodeColumn(Sheet sheet, int headerRowIndex) {
        List<Integer> aliasedColumns = aliasedColumns(sheet, headerRowIndex, KCR_CODE_ALIASES);
        Map<Integer, Integer> codeMatches = new HashMap<>();
        Map<Integer, Integer> filled = new HashMap<>();
        int lastRow = Math.min(sheet.getLastRowNum(), headerRowIndex + CODE_COLUMN_SAMPLE_ROWS);
        for (int i = headerRowIndex + 1; i <= lastRow; i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            for (Cell cell : row) {
                String value = text(cell);
                if (value == null) {
                    continue;
                }
                filled.merge(cell.getColumnIndex(), 1, Integer::sum);
                if (matchesKcrCode(value)) {
                    codeMatches.merge(cell.getColumnIndex(), 1, Integer::sum);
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

    static List<Integer> aliasedColumns(Sheet sheet, int headerRowIndex, List<String> aliases) {
        Row header = sheet.getRow(headerRowIndex);
        if (header == null) {
            return List.of();
        }
        return StreamSupport.stream(header.spliterator(), false)
                .filter(cell -> {
                    String normalized = normalizeHeader(text(cell));
                    return normalized != null && aliases.contains(normalized);
                })
                .map(Cell::getColumnIndex)
                .toList();
    }
}

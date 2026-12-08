package ru.quard0r.kcrbackend.analytics;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;
import ru.quard0r.kcrbackend.analytics.dto.SheetSpec;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class XlsxWriter
{
    private static final int MAX_SHEET_NAME_LENGTH = 31;
    private static final int MIN_COLUMN_WIDTH = 8;
    private static final int MAX_COLUMN_WIDTH = 60;
    private static final String FORMULA_PREFIX = "'";
    private static final String FORBIDDEN_SHEET_NAME_CHARACTERS = "[\\[\\]:*?/\\\\]";
    private static final String DEFAULT_SHEET_NAME = "Sheet";

    public byte[] write(List<SheetSpec> sheets)
    {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream output = new ByteArrayOutputStream())
        {
            CellStyle headerStyle = headerStyle(workbook);
            Set<String> usedSheetNames = new HashSet<>();
            for (SheetSpec sheetSpec : sheets)
            {
                String sheetName = uniqueSheetName(sheetSpec.title(), usedSheetNames);
                appendSheet(workbook, sheetName, headerStyle, sheetSpec);
            }
            workbook.write(output);
            return output.toByteArray();
        }
        catch (IOException e)
        {
            throw new DomainException(ErrorCode.INTERNAL_ERROR, "Unable to render the xlsx workbook");
        }
    }

    private static void appendSheet(XSSFWorkbook workbook, String sheetName, CellStyle headerStyle, SheetSpec sheetSpec)
    {
        Sheet sheet = workbook.createSheet(sheetName);
        List<String> columns = sheetSpec.columns();
        Row header = sheet.createRow(0);
        for (int column = 0; column < columns.size(); column++)
        {
            Cell cell = header.createCell(column);
            cell.setCellStyle(headerStyle);
            cell.setCellValue(safeText(columns.get(column)));
        }
        List<List<Object>> rows = sheetSpec.rows();
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++)
        {
            Row row = sheet.createRow(rowIndex + 1);
            List<Object> cells = rows.get(rowIndex);
            for (int column = 0; column < cells.size(); column++)
            {
                setCellValue(row.createCell(column), cells.get(column));
            }
        }
        sheet.createFreezePane(0, 1);
        applyColumnWidths(sheet, columns, rows);
    }

    private static void setCellValue(Cell cell, Object value)
    {
        if (value == null)
        {
            cell.setBlank();
            return;
        }
        if (value instanceof Number number)
        {
            cell.setCellValue(number.doubleValue());
            return;
        }
        cell.setCellValue(safeText(String.valueOf(value)));
    }

    private static String safeText(String value)
    {
        return startsWithFormulaTrigger(value) ? FORMULA_PREFIX + value : value;
    }

    private static boolean startsWithFormulaTrigger(String value)
    {
        if (value == null || value.isEmpty())
        {
            return false;
        }
        char first = value.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r';
    }

    private static void applyColumnWidths(Sheet sheet, List<String> columns, List<List<Object>> rows)
    {
        for (int column = 0; column < columns.size(); column++)
        {
            int width = columns.get(column) == null ? 0 : columns.get(column).length();
            for (List<Object> row : rows)
            {
                if (column < row.size() && row.get(column) != null)
                {
                    width = Math.max(width, String.valueOf(row.get(column)).length());
                }
            }
            sheet.setColumnWidth(column, Math.min(Math.max(width + 2, MIN_COLUMN_WIDTH), MAX_COLUMN_WIDTH) * 256);
        }
    }

    private static CellStyle headerStyle(XSSFWorkbook workbook)
    {
        Font font = workbook.createFont();
        font.setBold(true);
        CellStyle style = workbook.createCellStyle();
        style.setFont(font);
        return style;
    }

    private static String uniqueSheetName(String title, Set<String> usedNames)
    {
        String base = sanitizeSheetName(title);
        String candidate = base;
        int duplicateIndex = 1;
        while (usedNames.contains(candidate))
        {
            String suffix = " (" + duplicateIndex + ")";
            int baseLimit = Math.max(1, MAX_SHEET_NAME_LENGTH - suffix.length());
            String trimmedBase = base.length() > baseLimit ? base.substring(0, baseLimit) : base;
            candidate = trimmedBase + suffix;
            duplicateIndex++;
        }
        usedNames.add(candidate);
        return candidate;
    }

    private static String sanitizeSheetName(String title)
    {
        String cleaned = title == null ? "" : title.replaceAll(FORBIDDEN_SHEET_NAME_CHARACTERS, " ").trim();
        if (cleaned.isEmpty())
        {
            cleaned = DEFAULT_SHEET_NAME;
        }
        return cleaned.length() > MAX_SHEET_NAME_LENGTH ? cleaned.substring(0, MAX_SHEET_NAME_LENGTH) : cleaned;
    }
}

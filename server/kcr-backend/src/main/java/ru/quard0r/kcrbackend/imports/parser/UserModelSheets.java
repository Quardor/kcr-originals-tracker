package ru.quard0r.kcrbackend.imports.parser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class UserModelSheets {

    private UserModelSheets() {}

    static List<SheetModel> read(byte[] workbookBytes) throws IOException {
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(workbookBytes))) {
            List<SheetModel> sheets = new ArrayList<>();
            for (Sheet sheet : workbook) {
                sheets.add(readSheet(sheet, workbook));
            }
            return sheets;
        }
    }

    private static SheetModel readSheet(Sheet sheet, Workbook workbook) {
        SheetModel model = new SheetModel(
                sheet.getSheetName(), isDate1904(workbook), styleIndex -> styleFormat(workbook, styleIndex));
        for (Row row : sheet) {
            SheetRow sheetRow = new SheetRow(row.getRowNum());
            for (Cell cell : row) {
                sheetRow.put(readCell(cell));
            }
            model.put(sheetRow);
        }
        return model;
    }

    private static SheetCell readCell(Cell cell) {
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        int columnIndex = cell.getColumnIndex();
        int styleIndex = styleIndexOf(cell);
        return switch (type) {
            case STRING -> SheetCell.text(columnIndex, cell.getStringCellValue(), styleIndex);
            case NUMERIC -> SheetCell.number(columnIndex, cell.getNumericCellValue(), styleIndex);
            case BOOLEAN -> SheetCell.flag(columnIndex, cell.getBooleanCellValue(), styleIndex);
            case BLANK -> SheetCell.blank(columnIndex, styleIndex);
            default -> SheetCell.error(columnIndex, styleIndex);
        };
    }

    private static int styleIndexOf(Cell cell) {
        CellStyle style = cell.getCellStyle();
        return style == null ? -1 : style.getIndex();
    }

    private static StyleFormat styleFormat(Workbook workbook, int styleIndex) {
        CellStyle style = workbook.getCellStyleAt(styleIndex);
        return style == null ? null : new StyleFormat(style.getDataFormat(), style.getDataFormatString());
    }

    private static boolean isDate1904(Workbook workbook) {
        if (workbook instanceof XSSFWorkbook xssfWorkbook) {
            return xssfWorkbook.isDate1904();
        }
        if (workbook instanceof HSSFWorkbook hssfWorkbook) {
            return hssfWorkbook.getWorkbook().isUsing1904DateWindowing();
        }
        return false;
    }
}

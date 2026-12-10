package ru.quard0r.kcrbackend.analytics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.util.PaneInformation;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTPane;
import ru.quard0r.kcrbackend.analytics.dto.SheetSpec;

class XlsxWriterTest {
    private final XlsxWriter xlsxWriter = new XlsxWriter();

    @Test
    void writeCreatesOneSheetPerSpecAndSanitizesDuplicateNames() throws IOException {
        byte[] content = xlsxWriter.write(List.of(
                SheetSpec.builder()
                        .title("Итоги")
                        .columns(List.of("Показатель"))
                        .rows(List.of())
                        .build(),
                SheetSpec.builder()
                        .title("Итоги")
                        .columns(List.of("Показатель"))
                        .rows(List.of())
                        .build(),
                SheetSpec.builder()
                        .title("a[b]c:d*e?f/g\\h")
                        .columns(List.of("Колонка"))
                        .rows(List.of())
                        .build()));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            assertEquals(3, workbook.getNumberOfSheets());
            assertEquals("Итоги", workbook.getSheetName(0));
            assertEquals("Итоги (1)", workbook.getSheetName(1));
            assertEquals("a b c d e f g h", workbook.getSheetName(2));
        }
    }

    @Test
    void writeTruncatesLongSheetNamesForDeduplication() throws IOException {
        String longTitle = "Т".repeat(35);
        byte[] content = xlsxWriter.write(List.of(
                SheetSpec.builder()
                        .title(longTitle)
                        .columns(List.of("Колонка"))
                        .rows(List.of())
                        .build(),
                SheetSpec.builder()
                        .title(longTitle)
                        .columns(List.of("Колонка"))
                        .rows(List.of())
                        .build()));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            assertEquals(2, workbook.getNumberOfSheets());
            assertEquals(31, workbook.getSheetName(0).length());
            assertTrue(workbook.getSheetName(1).length() <= 31);
            assertTrue(workbook.getSheetName(1).endsWith(" (1)"));
        }
    }

    @Test
    void writeNeutralizesFormulaLikeStringsInHeadersAndCells() throws IOException {
        SheetSpec sheet = SheetSpec.builder()
                .title("=cmd")
                .columns(List.of("=1+1", "Обычная"))
                .rows(List.of(List.of("=HYPERLINK(\"http://example.com\")", "+7", "-2", "@risk", "\tTab", "\rCR")))
                .build();

        byte[] content = xlsxWriter.write(List.of(sheet));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            assertEquals("=cmd", workbook.getSheetName(0));
            assertEquals("'=1+1", workbook.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
            assertEquals("Обычная", workbook.getSheetAt(0).getRow(0).getCell(1).getStringCellValue());
            for (int column = 0; column < 6; column++) {
                String value = workbook.getSheetAt(0).getRow(1).getCell(column).getStringCellValue();
                assertTrue(value.startsWith("'"), "cell must be neutralized: " + value);
            }
        }
    }

    @Test
    void writeStoresNumbersAsNumericCellsAndNullAsBlank() throws IOException {
        SheetSpec sheet = SheetSpec.builder()
                .title("Итоги")
                .columns(List.of("Число", "Пусто", "Текст"))
                .rows(List.of(Arrays.asList(33.33, null, "Всё передано")))
                .build();

        byte[] content = xlsxWriter.write(List.of(sheet));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            assertEquals(
                    CellType.NUMERIC,
                    workbook.getSheetAt(0).getRow(1).getCell(0).getCellType());
            assertEquals(33.33, workbook.getSheetAt(0).getRow(1).getCell(0).getNumericCellValue());
            assertEquals(
                    CellType.BLANK, workbook.getSheetAt(0).getRow(1).getCell(1).getCellType());
            assertEquals(
                    CellType.STRING, workbook.getSheetAt(0).getRow(1).getCell(2).getCellType());
        }
    }

    @Test
    void writeFreezesHeaderRowAndBoundsColumnWidths() throws IOException {
        SheetSpec sheet = SheetSpec.builder()
                .title("Итоги")
                .columns(List.of("К", "Показатель".repeat(12)))
                .rows(List.of(List.of(1, 2)))
                .build();

        byte[] content = xlsxWriter.write(List.of(sheet));

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(content))) {
            XSSFSheet renderedSheet = workbook.getSheetAt(0);
            PaneInformation pane = renderedSheet.getPaneInformation();
            CTPane writtenPane = renderedSheet
                    .getCTWorksheet()
                    .getSheetViews()
                    .getSheetViewArray(0)
                    .getPane();
            assertTrue(pane != null && pane.isFreezePane());
            assertEquals(1.0, writtenPane.getYSplit(), 0.0);
            assertEquals("A2", writtenPane.getTopLeftCell());
            assertEquals(8 * 256, renderedSheet.getColumnWidth(0));
            assertEquals(60 * 256, renderedSheet.getColumnWidth(1));
        }
    }
}

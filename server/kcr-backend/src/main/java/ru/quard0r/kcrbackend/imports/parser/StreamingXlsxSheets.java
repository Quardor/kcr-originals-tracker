package ru.quard0r.kcrbackend.imports.parser;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.xml.sax.SAXException;

final class StreamingXlsxSheets {

    private StreamingXlsxSheets() {}

    static List<SheetModel> read(byte[] workbookBytes) throws IOException {
        try (OPCPackage pkg = OPCPackage.open(new ByteArrayInputStream(workbookBytes))) {
            XSSFReader reader = new XSSFReader(pkg);
            SharedStrings sharedStrings = sharedStrings(pkg);
            StylesTable styles = reader.getStylesTable();
            boolean date1904 = XlsxWorkbookDateSystem.isDate1904(reader);
            List<SheetModel> sheets = new ArrayList<>();
            XSSFReader.SheetIterator iterator = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (iterator.hasNext()) {
                try (InputStream stream = iterator.next()) {
                    sheets.add(XlsxSheetReader.readSheet(
                            iterator.getSheetName(), stream, sharedStrings, styles, date1904));
                }
            }
            return sheets;
        } catch (OpenXML4JException e) {
            throw new IOException(e);
        }
    }

    private static SharedStrings sharedStrings(OPCPackage pkg) throws IOException {
        try {
            return new ReadOnlySharedStringsTable(pkg, false);
        } catch (SAXException e) {
            throw new POIXMLException(e);
        }
    }

    static StyleFormat styleFormat(StylesTable styles, int styleIndex) {
        XSSFCellStyle style = styles.getStyleAt(styleIndex);
        return style == null ? null : new StyleFormat(style.getDataFormat(), style.getDataFormatString());
    }
}

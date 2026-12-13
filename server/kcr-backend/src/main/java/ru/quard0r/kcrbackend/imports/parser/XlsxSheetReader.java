package ru.quard0r.kcrbackend.imports.parser;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.ExceptionUtil;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.xmlbeans.impl.values.XmlValueOutOfRangeException;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

final class XlsxSheetReader extends DefaultHandler {

    private static final Pattern UTF_PATTERN = Pattern.compile("_x([0-9A-Fa-f]{4})_");
    private static final String NUMERIC_CELL_TYPE = "n";
    private static final String SHARED_STRING_CELL_TYPE = "s";
    private static final String FORMULA_STRING_CELL_TYPE = "str";
    private static final String INLINE_STRING_CELL_TYPE = "inlineStr";
    private static final String BOOLEAN_CELL_TYPE = "b";
    private static final String ERROR_CELL_TYPE = "e";
    private static final String ARRAY_FORMULA_TYPE = "array";
    private static final String DATA_TABLE_FORMULA_TYPE = "dataTable";
    private static final String TRUE_AS_STRING = "1";

    private final SharedStrings sharedStrings;
    private final SheetModel sheet;
    private final List<CellRangeAddress> arrayFormulaRanges = new ArrayList<>();

    private boolean firstColsBlockParsed;
    private boolean inFirstColsBlock;

    private SheetRow row;
    private boolean inCell;
    private int cellColumnIndex;
    private int cellStyleIndex;
    private String cellType;
    private boolean hasFormula;
    private String formulaType;
    private boolean hasValue;
    private boolean inValue;
    private final StringBuilder valueText = new StringBuilder();
    private boolean hasInlineString;
    private boolean inInlineString;
    private boolean hasInlineRun;
    private boolean inInlineRun;
    private boolean inPhoneticRun;
    private boolean inInlineText;
    private final StringBuilder plainInlineText = new StringBuilder();
    private final StringBuilder runInlineText = new StringBuilder();

    private XlsxSheetReader(String sheetName, SharedStrings sharedStrings, StylesTable styles, boolean date1904) {
        this.sharedStrings = sharedStrings;
        this.sheet = new SheetModel(
                sheetName,
                date1904,
                styleIndex -> styles == null ? null : StreamingXlsxSheets.styleFormat(styles, styleIndex));
    }

    static SheetModel readSheet(
            String sheetName,
            InputStream sheetStream,
            SharedStrings sharedStrings,
            StylesTable styles,
            boolean date1904)
            throws IOException {
        XlsxSheetReader handler = new XlsxSheetReader(sheetName, sharedStrings, styles, date1904);
        try {
            XMLReader xmlReader = XMLHelper.newXMLReader();
            xmlReader.setContentHandler(handler);
            xmlReader.parse(new InputSource(sheetStream));
        } catch (ParserConfigurationException | SAXException e) {
            throw new POIXMLException(e);
        }
        handler.applyArrayFormulaFixup();
        return handler.sheet;
    }

    private void applyArrayFormulaFixup() {
        for (CellRangeAddress range : arrayFormulaRanges) {
            for (int rowIndex = range.getFirstRow(); rowIndex <= range.getLastRow(); rowIndex++) {
                SheetRow sheetRow = sheet.row(rowIndex);
                if (sheetRow == null) {
                    continue;
                }
                for (int columnIndex = range.getFirstColumn(); columnIndex <= range.getLastColumn(); columnIndex++) {
                    SheetCell cell = sheetRow.cell(columnIndex);
                    if (cell != null && cell.kind() == CellKind.BLANK) {
                        sheetRow.put(SheetCell.number(columnIndex, 0.0, cell.styleIndex()));
                    }
                }
            }
        }
    }

    @Override
    public void startElement(String uri, String localName, String name, Attributes attributes) {
        switch (localName) {
            case "cols" -> {
                if (!firstColsBlockParsed) {
                    inFirstColsBlock = true;
                }
            }
            case "col" -> {
                if (inFirstColsBlock) {
                    readColumnStyle(attributes);
                }
            }
            case "row" -> row = new SheetRow(rowIndexOf(attributes));
            case "c" -> readCellStart(attributes);
            case "v" -> {
                if (inCell) {
                    hasValue = true;
                    inValue = true;
                    valueText.setLength(0);
                }
            }
            case "f" -> readFormulaStart(attributes);
            case "is" -> {
                if (inCell) {
                    hasInlineString = true;
                    inInlineString = true;
                    hasInlineRun = false;
                    inInlineRun = false;
                    plainInlineText.setLength(0);
                    runInlineText.setLength(0);
                }
            }
            case "r" -> {
                if (inInlineString) {
                    hasInlineRun = true;
                    inInlineRun = true;
                }
            }
            case "rPh" -> {
                if (inInlineString) {
                    inPhoneticRun = true;
                }
            }
            case "t" -> {
                if (inInlineString && !inPhoneticRun) {
                    inInlineText = true;
                }
            }
            default -> {}
        }
    }

    @Override
    public void endElement(String uri, String localName, String name) {
        switch (localName) {
            case "cols" -> {
                if (inFirstColsBlock) {
                    inFirstColsBlock = false;
                    firstColsBlockParsed = true;
                }
            }
            case "row" -> {
                sheet.put(row);
                row = null;
            }
            case "c" -> {
                row.put(buildCell());
                inCell = false;
                inValue = false;
                inInlineString = false;
                inInlineRun = false;
                inPhoneticRun = false;
                inInlineText = false;
            }
            case "v" -> inValue = false;
            case "is" -> {
                inInlineString = false;
                inInlineRun = false;
            }
            case "r" -> inInlineRun = false;
            case "rPh" -> inPhoneticRun = false;
            case "t" -> inInlineText = false;
            default -> {}
        }
    }

    @Override
    public void characters(char[] buffer, int start, int length) {
        if (inValue) {
            valueText.append(buffer, start, length);
        } else if (inInlineText) {
            if (inInlineRun) {
                runInlineText.append(buffer, start, length);
            } else {
                plainInlineText.append(buffer, start, length);
            }
        }
    }

    private void readColumnStyle(Attributes attributes) {
        long firstColumn = columnBound(attributes.getValue("min"));
        long lastColumn = columnBound(attributes.getValue("max"));
        String styleAttribute = attributes.getValue("style");
        int styleIndex = styleAttribute == null ? 0 : Math.toIntExact(parseLongAttribute(styleAttribute));
        sheet.addColumnStyleRange(Math.toIntExact(firstColumn - 1), Math.toIntExact(lastColumn - 1), styleIndex);
    }

    private long columnBound(String value) {
        return value == null ? 0 : parseLongAttribute(value);
    }

    private long parseLongAttribute(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new XmlValueOutOfRangeException("Invalid attribute value '" + value + "'");
        }
    }

    private int rowIndexOf(Attributes attributes) {
        String rowNumber = attributes.getValue("r");
        if (rowNumber != null) {
            return Math.toIntExact(parseLongAttribute(rowNumber) - 1);
        }
        int nextRowNum = sheet.lastRowNum() + 2;
        if (nextRowNum == 2 && !sheet.hasRows()) {
            nextRowNum = 1;
        }
        return nextRowNum - 1;
    }

    private void readCellStart(Attributes attributes) {
        inCell = true;
        String reference = attributes.getValue("r");
        if (reference != null) {
            cellColumnIndex = columnIndex(reference);
        } else {
            cellColumnIndex = row.hasCells() ? row.lastCellColumn() + 1 : 0;
        }
        String styleAttribute = attributes.getValue("s");
        cellStyleIndex = styleAttribute == null ? -1 : Math.toIntExact(parseLongAttribute(styleAttribute));
        cellType = attributes.getValue("t");
        hasFormula = false;
        formulaType = null;
        hasValue = false;
        inValue = false;
        hasInlineString = false;
        inInlineString = false;
        hasInlineRun = false;
        inInlineRun = false;
        inPhoneticRun = false;
        inInlineText = false;
        valueText.setLength(0);
        plainInlineText.setLength(0);
        runInlineText.setLength(0);
    }

    private int columnIndex(String reference) {
        try {
            return new CellReference(reference).getCol();
        } catch (IllegalArgumentException e) {
            throw new XmlValueOutOfRangeException("Invalid cell reference '" + reference + "'");
        }
    }

    private void readFormulaStart(Attributes attributes) {
        if (!inCell) {
            return;
        }
        hasFormula = true;
        formulaType = attributes.getValue("t");
        if (ARRAY_FORMULA_TYPE.equals(formulaType)) {
            String range = attributes.getValue("ref");
            if (range != null) {
                arrayFormulaRanges.add(CellRangeAddress.valueOf(range));
            }
        }
    }

    private SheetCell buildCell() {
        String type = cellType == null ? NUMERIC_CELL_TYPE : cellType;
        return switch (type) {
            case SHARED_STRING_CELL_TYPE -> SheetCell.text(cellColumnIndex, sharedStringText(), cellStyleIndex);
            case FORMULA_STRING_CELL_TYPE ->
                SheetCell.text(cellColumnIndex, utfDecode(hasValue ? value() : ""), cellStyleIndex);
            case INLINE_STRING_CELL_TYPE -> SheetCell.text(cellColumnIndex, inlineStringText(), cellStyleIndex);
            case NUMERIC_CELL_TYPE -> numericCell();
            case BOOLEAN_CELL_TYPE ->
                SheetCell.flag(cellColumnIndex, hasValue && TRUE_AS_STRING.equals(value()), cellStyleIndex);
            case ERROR_CELL_TYPE -> SheetCell.error(cellColumnIndex, cellStyleIndex);
            default -> throw new XmlValueOutOfRangeException("Unexpected cell type '" + type + "'");
        };
    }

    private SheetCell numericCell() {
        boolean formula = hasFormula && !DATA_TABLE_FORMULA_TYPE.equals(formulaType);
        if (!hasValue) {
            return formula
                    ? SheetCell.number(cellColumnIndex, 0.0, cellStyleIndex)
                    : SheetCell.blank(cellColumnIndex, cellStyleIndex);
        }
        String value = value();
        return SheetCell.number(cellColumnIndex, value.isEmpty() ? 0.0 : parseNumeric(value), cellStyleIndex);
    }

    private double parseNumeric(String value) {
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException("Cannot get a numeric value from a text cell");
        }
    }

    private String sharedStringText() {
        if (!hasValue) {
            return "";
        }
        try {
            int index = Integer.parseInt(value().trim());
            return sharedStrings.getItemAt(index).getString();
        } catch (Throwable t) {
            if (ExceptionUtil.isFatal(t)) {
                ExceptionUtil.rethrow(t);
            }
            return "";
        }
    }

    private String inlineStringText() {
        if (!hasInlineString) {
            return hasValue ? utfDecode(value()) : "";
        }
        return utfDecode(hasInlineRun ? runInlineText.toString() : plainInlineText.toString());
    }

    private String value() {
        return valueText.toString();
    }

    private static String utfDecode(String value) {
        if (value == null || !value.contains("_x")) {
            return value;
        }
        StringBuilder decoded = new StringBuilder();
        Matcher matcher = UTF_PATTERN.matcher(value);
        int index = 0;
        while (matcher.find()) {
            int position = matcher.start();
            if (position > index) {
                decoded.append(value, index, position);
            }
            decoded.append((char) Integer.decode("0x" + matcher.group(1)).intValue());
            index = matcher.end();
        }
        if (index == 0) {
            return value;
        }
        decoded.append(value.substring(index));
        return decoded.toString();
    }
}

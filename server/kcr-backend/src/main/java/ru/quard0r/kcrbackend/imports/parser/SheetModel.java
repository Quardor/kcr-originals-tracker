package ru.quard0r.kcrbackend.imports.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.IntFunction;

final class SheetModel {

    private final String name;
    private final boolean date1904;
    private final IntFunction<StyleFormat> styleFormats;
    private final TreeMap<Integer, SheetRow> rows = new TreeMap<>();
    private final List<ColumnStyleRange> columnStyleRanges = new ArrayList<>();

    SheetModel(String name, boolean date1904, IntFunction<StyleFormat> styleFormats) {
        this.name = name;
        this.date1904 = date1904;
        this.styleFormats = styleFormats;
    }

    String name() {
        return name;
    }

    boolean isDate1904() {
        return date1904;
    }

    SheetRow row(int rowIndex) {
        return rows.get(rowIndex);
    }

    void put(SheetRow row) {
        rows.put(row.rowIndex(), row);
    }

    boolean hasRows() {
        return !rows.isEmpty();
    }

    int lastRowNum() {
        return rows.isEmpty() ? -1 : rows.lastKey();
    }

    void addColumnStyleRange(int firstColumnIndex, int lastColumnIndex, int styleIndex) {
        columnStyleRanges.add(new ColumnStyleRange(firstColumnIndex, lastColumnIndex, styleIndex));
    }

    StyleFormat cellStyleFormat(SheetCell cell) {
        int styleIndex = cell.styleIndex();
        StyleFormat format = styleIndex >= 0 ? styleFormats.apply(styleIndex) : null;
        if (format == null) {
            int columnStyleIndex = columnStyleIndex(cell.columnIndex());
            format = styleFormats.apply(columnStyleIndex < 0 ? 0 : columnStyleIndex);
        }
        return format;
    }

    private int columnStyleIndex(int columnIndex) {
        for (ColumnStyleRange range : columnStyleRanges) {
            if (range.contains(columnIndex)) {
                return range.styleIndex();
            }
        }
        return -1;
    }

    private record ColumnStyleRange(int firstColumnIndex, int lastColumnIndex, int styleIndex) {

        boolean contains(int columnIndex) {
            return columnIndex >= firstColumnIndex && columnIndex <= lastColumnIndex;
        }
    }
}

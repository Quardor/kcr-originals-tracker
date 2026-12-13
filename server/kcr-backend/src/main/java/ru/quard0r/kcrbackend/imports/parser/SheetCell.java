package ru.quard0r.kcrbackend.imports.parser;

record SheetCell(
        int columnIndex, CellKind kind, String stringValue, Double numericValue, Boolean booleanValue, int styleIndex) {

    static SheetCell text(int columnIndex, String value, int styleIndex) {
        return new SheetCell(columnIndex, CellKind.STRING, value, null, null, styleIndex);
    }

    static SheetCell number(int columnIndex, double value, int styleIndex) {
        return new SheetCell(columnIndex, CellKind.NUMERIC, null, value, null, styleIndex);
    }

    static SheetCell flag(int columnIndex, boolean value, int styleIndex) {
        return new SheetCell(columnIndex, CellKind.BOOLEAN, null, null, value, styleIndex);
    }

    static SheetCell error(int columnIndex, int styleIndex) {
        return new SheetCell(columnIndex, CellKind.ERROR, null, null, null, styleIndex);
    }

    static SheetCell blank(int columnIndex, int styleIndex) {
        return new SheetCell(columnIndex, CellKind.BLANK, null, null, null, styleIndex);
    }
}

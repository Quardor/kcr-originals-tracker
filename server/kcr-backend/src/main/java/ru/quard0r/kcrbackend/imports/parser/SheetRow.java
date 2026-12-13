package ru.quard0r.kcrbackend.imports.parser;

import java.util.Iterator;
import java.util.TreeMap;

final class SheetRow implements Iterable<SheetCell> {

    private final int rowIndex;
    private final TreeMap<Integer, SheetCell> cells = new TreeMap<>();

    SheetRow(int rowIndex) {
        this.rowIndex = rowIndex;
    }

    int rowIndex() {
        return rowIndex;
    }

    SheetCell cell(int columnIndex) {
        return cells.get(columnIndex);
    }

    void put(SheetCell cell) {
        cells.put(cell.columnIndex(), cell);
    }

    boolean hasCells() {
        return !cells.isEmpty();
    }

    int lastCellColumn() {
        return cells.lastKey();
    }

    @Override
    public Iterator<SheetCell> iterator() {
        return cells.values().iterator();
    }
}

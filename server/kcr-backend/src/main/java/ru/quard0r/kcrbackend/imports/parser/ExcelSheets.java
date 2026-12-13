package ru.quard0r.kcrbackend.imports.parser;

import java.io.IOException;
import java.util.List;

final class ExcelSheets {

    private static final byte ZIP_FIRST_BYTE = 'P';
    private static final byte ZIP_SECOND_BYTE = 'K';

    private ExcelSheets() {}

    static List<SheetModel> read(byte[] workbookBytes) throws IOException {
        if (workbookBytes.length >= 2 && workbookBytes[0] == ZIP_FIRST_BYTE && workbookBytes[1] == ZIP_SECOND_BYTE) {
            return StreamingXlsxSheets.read(workbookBytes);
        }
        return UserModelSheets.read(workbookBytes);
    }
}

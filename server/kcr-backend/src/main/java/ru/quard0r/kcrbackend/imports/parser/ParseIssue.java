package ru.quard0r.kcrbackend.imports.parser;

import java.util.Map;

public record ParseIssue(
        String sheet,
        Integer row,
        String column,
        String message,
        Object partialCommand,
        Map<String, String> problemFields
) {
    public ParseIssue(String sheet, Integer row, String column, String message)
    {
        this(sheet, row, column, message, null, null);
    }
}

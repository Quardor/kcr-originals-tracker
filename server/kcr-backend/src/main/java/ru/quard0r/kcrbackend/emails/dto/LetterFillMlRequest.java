package ru.quard0r.kcrbackend.emails.dto;

import java.util.Map;

public record LetterFillMlRequest (
        String templateSubject,
        String templateBody,
        Map<String, String> facts
){
}

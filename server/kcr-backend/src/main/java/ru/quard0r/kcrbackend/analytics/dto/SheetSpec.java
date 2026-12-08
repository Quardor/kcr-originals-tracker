package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record SheetSpec(
        String title,
        List<String> columns,
        List<List<Object>> rows)
{
}

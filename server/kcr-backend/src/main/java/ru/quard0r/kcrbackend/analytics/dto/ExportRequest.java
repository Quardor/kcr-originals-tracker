package ru.quard0r.kcrbackend.analytics.dto;

import jakarta.validation.constraints.Size;
import lombok.Builder;

@Builder
public record ExportRequest(
        String kind,
        @Size(max = 200)
        String title,
        TablePayload table)
{
    public static final int MAX_EXPORT_ROWS = 10000;
}

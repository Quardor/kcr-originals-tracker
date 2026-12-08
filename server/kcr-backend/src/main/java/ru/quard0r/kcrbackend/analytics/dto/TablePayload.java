package ru.quard0r.kcrbackend.analytics.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Builder;

import java.util.List;

@Builder
public record TablePayload(
        @NotBlank
        @Size(max = 200)
        String title,
        @NotEmpty
        @Size(max = 50)
        List<String> columns,
        @Size(max = ExportRequest.MAX_EXPORT_ROWS)
        List<List<Object>> rows)
{
    public List<List<Object>> rowsOrEmpty()
    {
        return rows == null ? List.of() : rows;
    }
}

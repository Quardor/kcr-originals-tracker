package ru.quard0r.kcrbackend.imports.dto;

import lombok.Builder;

@Builder
public record ImportSessionDetailResponse(
        ImportSessionResponse session,
        boolean stale
) {
}

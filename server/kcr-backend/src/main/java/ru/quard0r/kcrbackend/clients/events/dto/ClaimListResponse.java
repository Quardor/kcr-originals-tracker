package ru.quard0r.kcrbackend.clients.events.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record ClaimListResponse(
        long total,
        List<ClaimListItemResponse> items
) {
}

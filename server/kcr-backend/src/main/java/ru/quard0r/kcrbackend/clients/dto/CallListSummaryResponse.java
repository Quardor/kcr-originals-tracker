package ru.quard0r.kcrbackend.clients.dto;

import java.time.Instant;
import java.util.List;
import lombok.Builder;

@Builder
public record CallListSummaryResponse(
        int totalClients,
        long inWorkCount,
        Instant updatedAt,
        String updatedByDisplayName,
        List<CallListClientResponse> clients,
        int page,
        int size,
        long totalElements,
        int totalPages) {}

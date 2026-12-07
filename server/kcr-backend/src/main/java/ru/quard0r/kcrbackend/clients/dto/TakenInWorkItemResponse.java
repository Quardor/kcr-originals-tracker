package ru.quard0r.kcrbackend.clients.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.WorkStage;

import java.time.Instant;

@Builder
public record TakenInWorkItemResponse(
        Long clientId,
        String kcrCode,
        String clientName,
        String inn,
        Instant takenAt,
        String takenBy,
        WorkStage stage,
        String assigneeName,
        boolean inWork,
        Double currentUntransferredPercent,
        long openClaimsCount
) {
}

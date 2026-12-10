package ru.quard0r.kcrbackend.clients.dto;

import java.time.Instant;
import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.WorkStage;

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
        long openClaimsCount) {}

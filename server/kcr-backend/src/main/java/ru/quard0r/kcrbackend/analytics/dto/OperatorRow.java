package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

@Builder
public record OperatorRow(
        Long operatorId,
        String displayName,
        long inWork,
        long dueToday)
{
}

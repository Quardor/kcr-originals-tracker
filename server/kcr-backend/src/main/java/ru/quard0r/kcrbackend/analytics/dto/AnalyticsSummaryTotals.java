package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

@Builder
public record AnalyticsSummaryTotals(
        long clients,
        long withDebt,
        long notTransferredDocuments)
{
}

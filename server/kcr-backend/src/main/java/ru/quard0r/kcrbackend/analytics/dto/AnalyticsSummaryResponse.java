package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

import java.util.Map;

@Builder
public record AnalyticsSummaryResponse(
        AnalyticsSummaryTotals totals,
        Map<DynamicsCategory, Long> byDynamicsCategory,
        Map<WorkStage, Long> byStage)
{
    public static AnalyticsSummaryResponse from(AnalyticsSummaryTotals totals,
                                                Map<DynamicsCategory, Long> byDynamicsCategory,
                                                Map<WorkStage, Long> byStage)
    {
        return AnalyticsSummaryResponse.builder()
                .totals(totals)
                .byDynamicsCategory(byDynamicsCategory)
                .byStage(byStage)
                .build();
    }
}

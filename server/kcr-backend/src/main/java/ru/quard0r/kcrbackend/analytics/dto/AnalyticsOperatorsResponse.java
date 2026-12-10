package ru.quard0r.kcrbackend.analytics.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record AnalyticsOperatorsResponse(List<OperatorRow> operators, AnalyticsOperatorsTotals totals) {
    public static AnalyticsOperatorsResponse from(List<OperatorRow> operators, AnalyticsOperatorsTotals totals) {
        return AnalyticsOperatorsResponse.builder()
                .operators(operators)
                .totals(totals)
                .build();
    }
}

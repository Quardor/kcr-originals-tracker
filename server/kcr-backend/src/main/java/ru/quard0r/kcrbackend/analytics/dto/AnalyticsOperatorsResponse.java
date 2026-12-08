package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record AnalyticsOperatorsResponse(
        List<OperatorRow> operators,
        AnalyticsOperatorsTotals totals)
{
    public static AnalyticsOperatorsResponse from(List<OperatorRow> operators, AnalyticsOperatorsTotals totals)
    {
        return AnalyticsOperatorsResponse.builder()
                .operators(operators)
                .totals(totals)
                .build();
    }
}

package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record AnalyticsTopDebtResponse(
        List<TopDebtItem> items)
{
    public static AnalyticsTopDebtResponse from(List<TopDebtItem> items)
    {
        return AnalyticsTopDebtResponse.builder()
                .items(items)
                .build();
    }
}

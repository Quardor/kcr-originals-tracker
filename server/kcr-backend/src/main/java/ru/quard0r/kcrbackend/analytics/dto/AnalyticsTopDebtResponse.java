package ru.quard0r.kcrbackend.analytics.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record AnalyticsTopDebtResponse(List<TopDebtItem> items) {
    public static AnalyticsTopDebtResponse from(List<TopDebtItem> items) {
        return AnalyticsTopDebtResponse.builder().items(items).build();
    }
}

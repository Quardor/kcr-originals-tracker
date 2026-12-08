package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

import java.util.List;
import java.util.Map;

@Builder
public record AnalyticsDynamicsResponse(
        List<Map<String, Object>> series)
{
    public static AnalyticsDynamicsResponse from(List<Map<String, Object>> series)
    {
        return AnalyticsDynamicsResponse.builder()
                .series(series)
                .build();
    }
}

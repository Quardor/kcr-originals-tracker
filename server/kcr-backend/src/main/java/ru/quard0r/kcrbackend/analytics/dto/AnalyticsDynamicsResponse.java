package ru.quard0r.kcrbackend.analytics.dto;

import java.util.List;
import java.util.Map;
import lombok.Builder;

@Builder
public record AnalyticsDynamicsResponse(List<Map<String, Object>> series) {
    public static AnalyticsDynamicsResponse from(List<Map<String, Object>> series) {
        return AnalyticsDynamicsResponse.builder().series(series).build();
    }
}

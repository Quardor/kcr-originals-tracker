package ru.quard0r.kcrbackend.analytics.dto;

import lombok.Builder;

@Builder
public record AnalyticsOperatorsTotals(
        long assigned,
        long unassignedInPool,
        long dueToday,
        long dueTodayUnassigned)
{
}

package ru.quard0r.kcrbackend.clients.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record TakenInWorkResponse(
        long total,
        List<TakenInWorkItemResponse> items
) {
}

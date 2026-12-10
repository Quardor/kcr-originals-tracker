package ru.quard0r.kcrbackend.clients.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record TakenInWorkResponse(long total, List<TakenInWorkItemResponse> items) {}

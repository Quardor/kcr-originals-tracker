package ru.quard0r.kcrbackend.clients.events.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record ClaimListResponse(long total, List<ClaimListItemResponse> items) {}

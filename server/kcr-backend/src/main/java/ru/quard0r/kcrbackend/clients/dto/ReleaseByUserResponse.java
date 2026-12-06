package ru.quard0r.kcrbackend.clients.dto;

import lombok.Builder;

@Builder
public record ReleaseByUserResponse (
        Long userId,
        long releasedCount
) {}

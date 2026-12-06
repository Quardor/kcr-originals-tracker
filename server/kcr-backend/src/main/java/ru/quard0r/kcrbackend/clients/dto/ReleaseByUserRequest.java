package ru.quard0r.kcrbackend.clients.dto;

import jakarta.validation.constraints.NotNull;

public record ReleaseByUserRequest (
        @NotNull(message = "UserId must not be null")
        Long userId
) {}

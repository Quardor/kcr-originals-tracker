package ru.quard0r.kcrbackend.common.error;

import java.time.Instant;
import lombok.Builder;

@Builder
public record ErrorResponse(String code, String message, Instant timestamp) {

    public ErrorResponse(ErrorCode errorCode) {
        this(errorCode.name(), errorCode.getMessage(), Instant.now());
    }

    public ErrorResponse(ErrorCode errorCode, String message) {
        this(errorCode.name(), message, Instant.now());
    }
}

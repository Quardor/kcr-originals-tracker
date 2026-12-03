package ru.quard0r.kcrbackend.clients.letters.dto;

import lombok.Builder;

@Builder
public record LetterSendResponse(
        Long clientId,
        String to,
        String originalTo,
        String subject,
        String mode)
{
}

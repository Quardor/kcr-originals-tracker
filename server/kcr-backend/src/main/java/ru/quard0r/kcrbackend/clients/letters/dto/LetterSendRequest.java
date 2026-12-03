package ru.quard0r.kcrbackend.clients.letters.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LetterSendRequest(
        @NotBlank @Size(max = 200) String subject,
        @NotBlank @Size(max = 5000) String body,
        Boolean confirm)
{
}

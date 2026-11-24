package ru.quard0r.kcrbackend.letters.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Отправка письма клиенту (§11.9): тема и текст — уже проверенные и при
 * необходимости отредактированные сотрудником; confirm — явное подтверждение.
 */
public record LetterSendRequest (
        @NotBlank(message = "Subject must not be blank")
        @Size(max = 200, message = "Subject must be up to 200 characters")
        String subject,

        @NotBlank(message = "Body must not be blank")
        @Size(max = 20000, message = "Body must be up to 20000 characters")
        String body,

        @NotNull(message = "Confirmation is required")
        Boolean confirm
) {
}

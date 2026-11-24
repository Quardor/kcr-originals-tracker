package ru.quard0r.kcrbackend.letters.dto;

import lombok.Builder;

/**
 * Результат отправки: фактический конверт (в режиме заглушки — адрес перехвата),
 * исходный получатель из карточки клиента и режим доставки.
 */
@Builder
public record LetterSendResponse (
        Long clientId,
        String to,
        String originalTo,
        String subject,
        String mode
) {
}

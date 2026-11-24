package ru.quard0r.kcrbackend.letters;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import ru.quard0r.kcrbackend.clients.events.ClientEventService;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.letters.dto.LetterSendRequest;
import ru.quard0r.kcrbackend.letters.dto.LetterSendResponse;
import ru.quard0r.kcrbackend.users.model.User;

/**
 * Отправка письма клиенту (§11.9). Письмо — действие сотрудника, поэтому живёт
 * в бэкенде (владельце истории клиента), а kcr-ml остаётся read-only генератором
 * черновика. Отправка без явного подтверждения запрещена; факт отправки
 * фиксируется событием LETTER_SENT в истории клиента.
 *
 * <p>Транзакция намеренно не оборачивает отправку: внешний SMTP-вызов не должен
 * держать транзакцию БД; запись события идёт отдельной транзакцией после доставки.
 */
@Service
@RequiredArgsConstructor
public class LetterService {

    private final ClientRepository clientRepository;
    private final ClientEventService eventService;
    private final LetterMailDelivery mailDelivery;

    public LetterSendResponse send(Long clientId, LetterSendRequest request, User author) {
        if (!Boolean.TRUE.equals(request.confirm())) {
            throw new DomainException(ErrorCode.LETTER_CONFIRMATION_REQUIRED);
        }
        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> new DomainException(ErrorCode.CLIENT_NOT_FOUND));
        String recipient = client.getContactEmail();
        if (recipient == null || recipient.isBlank()) {
            throw new DomainException(ErrorCode.LETTER_RECIPIENT_MISSING);
        }
        LetterMailDelivery.Result delivery = mailDelivery.deliver(recipient.trim(), request.subject(), request.body());
        eventService.record(client, author, ClientEventType.LETTER_SENT,
                "Письмо отправлено: %s".formatted(request.subject()));
        return LetterSendResponse.builder()
                .clientId(client.getId())
                .to(delivery.to())
                .originalTo(delivery.originalTo())
                .subject(request.subject())
                .mode(delivery.mode())
                .build();
    }
}

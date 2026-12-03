package ru.quard0r.kcrbackend.clients.letters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.clients.events.ClientEventService;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.letters.dto.LetterSendRequest;
import ru.quard0r.kcrbackend.clients.letters.dto.LetterSendResponse;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LetterServiceTest
{

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private ClientEventService eventService;

    @Mock
    private LetterMailDelivery mailDelivery;

    @InjectMocks
    private LetterService letterService;

    private final User author = User.builder()
            .id(5L)
            .username("admin")
            .role(Role.ADMIN)
            .build();

    @Test
    void sendWithoutConfirmationIsRejected()
    {
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", false);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.LETTER_CONFIRMATION_REQUIRED, error.getErrorCode());
        verifyNoInteractions(clientRepository);
    }

    @Test
    void sendWithoutConfirmationFlagIsRejected()
    {
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", null);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.LETTER_CONFIRMATION_REQUIRED, error.getErrorCode());
        verifyNoInteractions(clientRepository);
    }

    @Test
    void sendForUnknownClientIsRejected()
    {
        when(clientRepository.findById(1L)).thenReturn(Optional.empty());
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", true);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.CLIENT_NOT_FOUND, error.getErrorCode());
        verifyNoInteractions(mailDelivery);
    }

    @Test
    void sendWithoutContactEmailIsRejected()
    {
        Client client = Client.builder()
                .id(1L)
                .kcrCode("KCR-1")
                .organizationName("ООО Клиент")
                .contactEmail(null)
                .build();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", true);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.LETTER_RECIPIENT_MISSING, error.getErrorCode());
        verifyNoInteractions(mailDelivery);
    }

    @Test
    void sendWithBlankContactEmailIsRejected()
    {
        Client client = Client.builder()
                .id(1L)
                .kcrCode("KCR-1")
                .organizationName("ООО Клиент")
                .contactEmail("   ")
                .build();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", true);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.LETTER_RECIPIENT_MISSING, error.getErrorCode());
        verifyNoInteractions(mailDelivery);
    }

    @Test
    void confirmedSendDeliversAndRecordsHistory()
    {
        Client client = Client.builder()
                .id(1L)
                .kcrCode("KCR-1")
                .organizationName("ООО Клиент")
                .contactEmail("client@example.ru")
                .build();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(mailDelivery.deliver("client@example.ru", "Тема письма", "Текст письма"))
                .thenReturn(new LetterMailDelivery.Result(
                        "client@example.ru", "client@example.ru", "smtp"));
        LetterSendRequest request = new LetterSendRequest("Тема письма", "Текст письма", true);

        LetterSendResponse response = letterService.send(1L, request, author);

        assertEquals(1L, response.clientId());
        assertEquals("client@example.ru", response.to());
        assertEquals("client@example.ru", response.originalTo());
        assertEquals("Тема письма", response.subject());
        assertEquals("smtp", response.mode());
        verify(eventService).record(client, author, ClientEventType.LETTER_SENT,
                "Письмо отправлено: Тема письма");
    }

    @Test
    void deliveryFailureIsNotRecordedInHistory()
    {
        Client client = Client.builder()
                .id(1L)
                .kcrCode("KCR-1")
                .organizationName("ООО Клиент")
                .contactEmail("client@example.ru")
                .build();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(mailDelivery.deliver(eq("client@example.ru"), any(), any()))
                .thenThrow(new DomainException(ErrorCode.LETTER_SEND_FAILED));
        LetterSendRequest request = new LetterSendRequest("Тема", "Текст письма", true);

        DomainException error = assertThrows(DomainException.class,
                () -> letterService.send(1L, request, author));

        assertEquals(ErrorCode.LETTER_SEND_FAILED, error.getErrorCode());
        verify(eventService, never()).record(any(), any(), any(), any());
    }
}

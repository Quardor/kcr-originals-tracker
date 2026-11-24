package ru.quard0r.kcrbackend.letters;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.clients.events.ClientEventService;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.letters.dto.LetterSendRequest;
import ru.quard0r.kcrbackend.letters.dto.LetterSendResponse;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LetterServiceTest {

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private ClientEventService eventService;

    @Mock
    private LetterMailDelivery mailDelivery;

    @InjectMocks
    private LetterService letterService;

    private Client client(String contactEmail) {
        return Client.builder()
                .id(1L)
                .kcrCode("ABC12345")
                .inn("123456789012")
                .organizationName("Organization")
                .contactEmail(contactEmail)
                .build();
    }

    private User admin() {
        return User.builder()
                .id(1L)
                .username("admin")
                .password("password123")
                .role(Role.ADMIN)
                .build();
    }

    @Test
    void sendRequiresExplicitConfirmation() {
        DomainException exception = assertThrows(DomainException.class, () ->
                letterService.send(1L, new LetterSendRequest("Subject", "Body", false), admin()));

        assertEquals(ErrorCode.LETTER_CONFIRMATION_REQUIRED, exception.getErrorCode());
        verifyNoInteractions(clientRepository, eventService, mailDelivery);
    }

    @Test
    void sendRejectsUnknownClient() {
        when(clientRepository.findById(42L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(DomainException.class, () ->
                letterService.send(42L, new LetterSendRequest("Subject", "Body", true), admin()));

        assertEquals(ErrorCode.CLIENT_NOT_FOUND, exception.getErrorCode());
        verifyNoInteractions(mailDelivery, eventService);
    }

    @Test
    void sendRequiresClientContactEmail() {
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client("  ")));

        DomainException exception = assertThrows(DomainException.class, () ->
                letterService.send(1L, new LetterSendRequest("Subject", "Body", true), admin()));

        assertEquals(ErrorCode.LETTER_RECIPIENT_MISSING, exception.getErrorCode());
        verify(mailDelivery, never()).deliver(anyString(), anyString(), anyString());
    }

    @Test
    void sendDeliversAndRecordsLetterSentEvent() {
        Client client = client("client@example.com");
        User admin = admin();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(mailDelivery.deliver("client@example.com", "Напоминание", "Текст письма"))
                .thenReturn(new LetterMailDelivery.Result("inbox@kcr.local", "client@example.com", "stub"));

        LetterSendResponse response = letterService.send(1L,
                new LetterSendRequest("Напоминание", "Текст письма", true), admin);

        assertEquals(1L, response.clientId());
        assertEquals("inbox@kcr.local", response.to());
        assertEquals("client@example.com", response.originalTo());
        assertEquals("stub", response.mode());
        assertEquals("Напоминание", response.subject());
        verify(eventService).record(client, admin, ClientEventType.LETTER_SENT,
                "Письмо отправлено: Напоминание");
    }
}

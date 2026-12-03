package ru.quard0r.kcrbackend.clients.letters;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LetterMailDeliveryTest
{

    @Mock
    private JavaMailSender mailSender;

    private LetterMailDelivery delivery;

    @BeforeEach
    void setUp()
    {
        delivery = new LetterMailDelivery(mailSender);
        ReflectionTestUtils.setField(delivery, "from", "noreply@kcr.local");
        ReflectionTestUtils.setField(delivery, "overrideTo", "");
        ReflectionTestUtils.setField(delivery, "mode", "smtp");
    }

    @Test
    void logModeDoesNotTouchSmtp()
    {
        ReflectionTestUtils.setField(delivery, "mode", "log");

        LetterMailDelivery.Result result = delivery.deliver("client@example.ru", "Тема", "Текст");

        assertEquals("log", result.mode());
        assertEquals("client@example.ru", result.to());
        verifyNoInteractions(mailSender);
    }

    @Test
    void smtpModeSendsToOriginalRecipient() throws Exception
    {
        MimeMessage message = newMessage();
        when(mailSender.createMimeMessage()).thenReturn(message);

        LetterMailDelivery.Result result = delivery.deliver("client@example.ru", "Тема", "Текст");

        assertEquals("smtp", result.mode());
        assertEquals("client@example.ru", result.to());
        assertEquals("client@example.ru", result.originalTo());
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage sent = captor.getValue();
        assertEquals("Тема", sent.getSubject());
        assertEquals("client@example.ru", sent.getAllRecipients()[0].toString());
        assertEquals("noreply@kcr.local", sent.getFrom()[0].toString());
    }

    @Test
    void overrideToBecomesStubAndKeepsOriginalRecipientHeader() throws Exception
    {
        ReflectionTestUtils.setField(delivery, "overrideTo", "inbox@kcr.local");
        MimeMessage message = newMessage();
        when(mailSender.createMimeMessage()).thenReturn(message);

        LetterMailDelivery.Result result = delivery.deliver("client@example.ru", "Тема", "Текст");

        assertEquals("stub", result.mode());
        assertEquals("inbox@kcr.local", result.to());
        assertEquals("client@example.ru", result.originalTo());
        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage sent = captor.getValue();
        assertEquals("client@example.ru", sent.getHeader("X-Original-To")[0]);
        assertEquals("inbox@kcr.local", sent.getAllRecipients()[0].toString());
    }

    @Test
    void blankOverrideKeepsSmtpMode()
    {
        ReflectionTestUtils.setField(delivery, "overrideTo", "   ");
        MimeMessage message = newMessage();
        when(mailSender.createMimeMessage()).thenReturn(message);

        LetterMailDelivery.Result result = delivery.deliver("client@example.ru", "Тема", "Текст");

        assertEquals("smtp", result.mode());
        assertEquals("client@example.ru", result.to());
    }

    @Test
    void blankModeDefaultsToSmtp()
    {
        ReflectionTestUtils.setField(delivery, "mode", "");
        MimeMessage message = newMessage();
        when(mailSender.createMimeMessage()).thenReturn(message);

        LetterMailDelivery.Result result = delivery.deliver("client@example.ru", "Тема", "Текст");

        assertEquals("smtp", result.mode());
    }

    @Test
    void smtpFailureIsReportedAsSendFailed()
    {
        MimeMessage message = newMessage();
        when(mailSender.createMimeMessage()).thenReturn(message);
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(MimeMessage.class));

        DomainException error = assertThrows(DomainException.class,
                () -> delivery.deliver("client@example.ru", "Тема", "Текст"));

        assertEquals(ErrorCode.LETTER_SEND_FAILED, error.getErrorCode());
    }

    private static MimeMessage newMessage()
    {
        return new MimeMessage(Session.getInstance(new Properties()));
    }
}

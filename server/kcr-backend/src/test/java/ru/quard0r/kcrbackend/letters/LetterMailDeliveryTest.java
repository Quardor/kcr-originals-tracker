package ru.quard0r.kcrbackend.letters;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LetterMailDeliveryTest {

    @Mock
    private JavaMailSender mailSender;

    @InjectMocks
    private LetterMailDelivery delivery;

    @Test
    void logModeDoesNotTouchSmtp() {
        ReflectionTestUtils.setField(delivery, "mode", "log");
        ReflectionTestUtils.setField(delivery, "overrideTo", "");
        ReflectionTestUtils.setField(delivery, "from", "noreply@kcr.local");

        LetterMailDelivery.Result result = delivery.deliver("client@example.com", "Тема", "Текст");

        assertEquals("log", result.mode());
        assertEquals("client@example.com", result.to());
        verify(mailSender, never()).send(any(MimeMessage.class));
    }

    @Test
    void overrideRedirectsToStubAddressAndKeepsOriginalRecipientInHeader() throws Exception {
        MimeMessage message = new MimeMessage(Session.getDefaultInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(message);
        ReflectionTestUtils.setField(delivery, "mode", "smtp");
        ReflectionTestUtils.setField(delivery, "overrideTo", "inbox@kcr.local");
        ReflectionTestUtils.setField(delivery, "from", "noreply@kcr.local");

        LetterMailDelivery.Result result = delivery.deliver("client@example.com", "Тема", "Текст");

        assertEquals("stub", result.mode());
        assertEquals("inbox@kcr.local", result.to());
        assertEquals("client@example.com", result.originalTo());
        verify(mailSender).send(message);
        assertEquals("client@example.com", message.getHeader("X-Original-To", ","));
        assertEquals("Тема", message.getSubject());
    }
}

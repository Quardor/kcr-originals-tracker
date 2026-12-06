package ru.quard0r.kcrbackend.emails;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

import java.nio.charset.StandardCharsets;

@Component
@Slf4j
public class MailSendingService
{

    private final ObjectProvider<JavaMailSender> mailSenders;
    private final String from;

    public MailSendingService(ObjectProvider<JavaMailSender> mailSenders,
                              @Value("${app.mail.from}") String from)
    {
        this.mailSenders = mailSenders;
        this.from = from;
    }

    public void send(String recipientEmail, String subject, String body)
    {
        JavaMailSender mailSender = mailSenders.getIfAvailable();
        if (mailSender == null)
        {
            throw new DomainException(ErrorCode.MAIL_NOT_CONFIGURED);
        }
        try
        {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(recipientEmail);
            helper.setSubject(subject);
            helper.setText(body);
            mailSender.send(message);
        }
        catch (MessagingException | MailException e)
        {
            log.error("SMTP send failed: {}", e.getMessage());
            throw new DomainException(ErrorCode.INTERNAL_ERROR);
        }
    }
}

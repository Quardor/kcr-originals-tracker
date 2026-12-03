package ru.quard0r.kcrbackend.clients.letters;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

import java.util.Locale;

@Component
@Slf4j
@RequiredArgsConstructor
public class LetterMailDelivery
{

    private final JavaMailSender mailSender;

    @Value("${app.mail.from:noreply@kcr.local}")
    private String from;

    @Value("${app.mail.override-to:}")
    private String overrideTo;

    @Value("${app.mail.mode:smtp}")
    private String mode;

    public record Result(String to, String originalTo, String mode)
    {
    }

    public Result deliver(String originalTo, String subject, String body)
    {
        String envelopeTo = overrideTo.isBlank() ? originalTo : overrideTo.trim();
        String deliveryMode = resolveMode();
        if ("log".equals(deliveryMode))
        {
            log.info("MAIL (log mode): to={} originalTo={} subject={}", envelopeTo, originalTo, subject);
            return new Result(envelopeTo, originalTo, deliveryMode);
        }
        try
        {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setTo(envelopeTo);
            helper.setFrom(from);
            helper.setSubject(subject);
            helper.setText(body, false);
            if (!overrideTo.isBlank())
            {
                message.setHeader("X-Original-To", originalTo);
            }
            mailSender.send(message);
        }
        catch (MessagingException | MailException error)
        {
            log.error("Mail delivery failed: {}", error.getClass().getSimpleName());
            throw new DomainException(ErrorCode.LETTER_SEND_FAILED);
        }
        return new Result(envelopeTo, originalTo, deliveryMode);
    }

    private String resolveMode()
    {
        if (!overrideTo.isBlank())
        {
            return "stub";
        }
        if (mode == null || mode.isBlank())
        {
            return "smtp";
        }
        return mode.trim().toLowerCase(Locale.ROOT);
    }
}

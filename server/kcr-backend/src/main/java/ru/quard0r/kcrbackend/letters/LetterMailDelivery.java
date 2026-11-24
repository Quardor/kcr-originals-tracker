package ru.quard0r.kcrbackend.letters;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;

import java.util.Locale;

/**
 * Доставка письма клиенту: реальный SMTP или режим-заглушка (§11.9).
 *
 * <p>Режимы {@code app.mail.mode}:
 * <ul>
 *   <li>{@code smtp} — отправка через JavaMailSender на настроенный SMTP-сервер;</li>
 *   <li>{@code log} — письмо не отправляется, адресат и тема пишутся в лог
 *       (стенд без почты; тело письма в лог не попадает).</li>
 * </ul>
 *
 * <p>Если задан {@code app.mail.override-to}, письмо принудительно уходит на этот
 * адрес (catch-all стенда) — режим доставки становится {@code stub}, а исходный
 * получатель сохраняется в заголовке {@code X-Original-To}. Так на тестовых данных
 * письма не попадают настоящим клиентам.
 */
@Component
@RequiredArgsConstructor
public class LetterMailDelivery {

    private static final Logger log = LoggerFactory.getLogger(LetterMailDelivery.class);

    private final JavaMailSender mailSender;

    @Value("${app.mail.from:noreply@kcr.local}")
    private String from;

    @Value("${app.mail.override-to:}")
    private String overrideTo;

    @Value("${app.mail.mode:smtp}")
    private String mode;

    /** Результат доставки: конверт, исходный получатель и режим. */
    public record Result (String to, String originalTo, String mode) {
    }

    public Result deliver(String originalTo, String subject, String body) {
        String envelopeTo = overrideTo.isBlank() ? originalTo : overrideTo.trim();
        String deliveryMode = resolveMode();
        if ("log".equals(deliveryMode)) {
            log.info("MAIL (log mode): to={} originalTo={} subject={}", envelopeTo, originalTo, subject);
            return new Result(envelopeTo, originalTo, deliveryMode);
        }
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, "UTF-8");
            helper.setTo(envelopeTo);
            helper.setFrom(from);
            helper.setSubject(subject);
            helper.setText(body, false);
            if (!overrideTo.isBlank()) {
                message.setHeader("X-Original-To", originalTo);
            }
            mailSender.send(message);
        } catch (MessagingException | MailException error) {
            log.error("Mail delivery failed: {}", error.getClass().getSimpleName());
            throw new DomainException(ErrorCode.LETTER_SEND_FAILED);
        }
        return new Result(envelopeTo, originalTo, deliveryMode);
    }

    private String resolveMode() {
        if (!overrideTo.isBlank()) {
            return "stub";
        }
        return mode == null || mode.isBlank() ? "smtp" : mode.trim().toLowerCase(Locale.ROOT);
    }
}

package ru.quard0r.kcrbackend.emails;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.nio.charset.StandardCharsets;

@Configuration
public class MailConfig {

    @Bean
    @ConditionalOnProperty(name = "app.mail.enabled", havingValue = "true")
    public JavaMailSenderImpl javaMailSender(@Value("${app.mail.host}") String host,
                                             @Value("${app.mail.port}") int port,
                                             @Value("${app.mail.username}") String username,
                                             @Value("${app.mail.password}") String password)
    {
        JavaMailSenderImpl mailSender = new JavaMailSenderImpl();
        mailSender.setHost(host);
        mailSender.setPort(port);
        mailSender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        if (!username.isBlank())
        {
            mailSender.setUsername(username);
            mailSender.setPassword(password);
        }
        return mailSender;
    }

    @Bean
    public MailDefaults mailDefaults(@Value("${app.mail.defaults.doxi-url:}") String doxiUrl,
                                     @Value("${app.mail.defaults.instruction-url:}") String instructionUrl,
                                     @Value("${app.mail.defaults.courier-address:}") String courierAddress,
                                     @Value("${app.mail.defaults.post-address:}") String postAddress)
    {
        return new MailDefaults(doxiUrl, instructionUrl, courierAddress, postAddress);
    }
}

package ru.quard0r.kcrbackend.emails.dto;

import java.util.List;
import lombok.Builder;
import ru.quard0r.kcrbackend.emails.model.EmailTemplate;

@Builder
public record EmailTemplateResponse(String code, String name, String subject, List<EmailExtraResponse> extras) {
    public static EmailTemplateResponse from(EmailTemplate template, List<EmailExtraResponse> extras) {
        return EmailTemplateResponse.builder()
                .code(template.getCode())
                .name(template.getName())
                .subject(template.getSubject())
                .extras(extras)
                .build();
    }
}

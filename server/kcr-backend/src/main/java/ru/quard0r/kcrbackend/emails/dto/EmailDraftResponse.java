package ru.quard0r.kcrbackend.emails.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.emails.model.EmailDraft;
import ru.quard0r.kcrbackend.emails.model.EmailDraftStatus;

import java.time.Instant;

@Builder
public record EmailDraftResponse (
        Long id,
        Long clientId,
        String templateCode,
        String templateName,
        String recipientEmail,
        String subject,
        String body,
        EmailDraftStatus status,
        Instant createdAt,
        Instant sentAt
){
    public static EmailDraftResponse from(EmailDraft draft, String templateName) {
        return EmailDraftResponse.builder()
                .id(draft.getId())
                .clientId(draft.getClient().getId())
                .templateCode(draft.getTemplateCode())
                .templateName(templateName)
                .recipientEmail(draft.getRecipientEmail())
                .subject(draft.getSubject())
                .body(draft.getBody())
                .status(draft.getStatus())
                .createdAt(draft.getCreatedAt())
                .sentAt(draft.getSentAt())
                .build();
    }
}

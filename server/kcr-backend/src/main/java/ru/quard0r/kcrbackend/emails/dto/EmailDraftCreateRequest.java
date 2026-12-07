package ru.quard0r.kcrbackend.emails.dto;

import java.util.Map;

public record EmailDraftCreateRequest (
        String templateCode,
        String recipientEmail,
        Map<String, String> extras
){
    public EmailDraftCreateRequest {
        templateCode = templateCode == null ? null : templateCode.trim();
        recipientEmail = recipientEmail == null ? null : recipientEmail.trim();
    }
}

package ru.quard0r.kcrbackend.emails.dto;

import ru.quard0r.kcrbackend.emails.MailDefaults;

import java.util.List;

public record EmailTemplatesResponse (
        List<EmailTemplateResponse> templates,
        MailDefaults defaults
){
}

package ru.quard0r.kcrbackend.emails.dto;

import java.util.List;

public record EmailTemplatesResponse (
        List<EmailTemplateResponse> templates
){
}

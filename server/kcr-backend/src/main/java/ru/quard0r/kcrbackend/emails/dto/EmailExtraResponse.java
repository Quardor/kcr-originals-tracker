package ru.quard0r.kcrbackend.emails.dto;

public record EmailExtraResponse (
        String key,
        String label,
        boolean required
){
}

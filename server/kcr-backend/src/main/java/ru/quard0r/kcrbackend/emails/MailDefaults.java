package ru.quard0r.kcrbackend.emails;

public record MailDefaults (
        String doxiUrl,
        String instructionUrl,
        String courierAddress,
        String postAddress
){
}

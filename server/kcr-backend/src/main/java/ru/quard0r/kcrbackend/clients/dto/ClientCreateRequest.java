package ru.quard0r.kcrbackend.clients.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.common.EmailNormalizer;
import ru.quard0r.kcrbackend.common.KcrCodeNormalizer;
import ru.quard0r.kcrbackend.common.validation.Inn;
import ru.quard0r.kcrbackend.common.validation.KcrCode;
import ru.quard0r.kcrbackend.common.validation.Kpp;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public record ClientCreateRequest (
        @NotBlank(message = "KCR code must not be blank")
        @KcrCode
        String kcrCode,

        @NotBlank(message = "INN must not be blank")
        @Inn
        String inn,

        @Kpp
        String kpp,

        @NotBlank(message = "Organization name must not be blank")
        @Size(max = 255, message = "Organization name must be up to 255 characters")
        String organizationName,

        @Size(max = 255, message = "Internal id must be up to 255 characters")
        String internalId,

        Set<ClientType> clientTypes,

        Boolean kcrActive,

        Boolean kcrBlocked,

        @Size(max = 255, message = "Tariff must be up to 255 characters")
        String tariff,

        @Size(max = 255, message = "Ekb travel time must be up to 255 characters")
        String ekbTravelTime,

        @Size(max = 255, message = "Manager must be up to 255 characters")
        String manager,

        List<String> flags,

        @Size(max = 255, message = "Contact person must be up to 255 characters")
        String contactPerson,

        @Size(max = 255, message = "Contact phone must be up to 255 characters")
        String contactPhone,

        @Email(message = "Contact email must be valid")
        @Size(max = 255, message = "Contact email must be up to 255 characters")
        String contactEmail,

        LocalDate workStartDate
) {

    public ClientCreateRequest {
        kcrCode = KcrCodeNormalizer.normalize(kcrCode);
        contactEmail = EmailNormalizer.normalize(contactEmail);
    }
}

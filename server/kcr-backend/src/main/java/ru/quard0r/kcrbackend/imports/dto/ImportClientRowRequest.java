package ru.quard0r.kcrbackend.imports.dto;

import jakarta.validation.constraints.NotBlank;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.common.validation.Inn;
import ru.quard0r.kcrbackend.common.validation.KcrCode;
import ru.quard0r.kcrbackend.common.validation.Kpp;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public record ImportClientRowRequest(
        @NotBlank @KcrCode String kcrCode,
        @Inn String inn,
        @Kpp String kpp,
        String organizationName,
        String internalId,
        Set<ClientType> clientTypes,
        Boolean kcrActive,
        Boolean kcrBlocked,
        String tariff,
        String ekbTravelTime,
        String manager,
        List<String> flags,
        String contactPerson,
        String contactPhone,
        String contactEmail,
        LocalDate workStartDate
) {
    public ImportClientRowRequest
    {
        kcrCode = normalizedUpper(kcrCode);
        inn = normalized(inn);
        kpp = normalized(kpp);
        organizationName = normalized(organizationName);
        internalId = normalized(internalId);
        tariff = normalized(tariff);
        ekbTravelTime = normalized(ekbTravelTime);
        manager = normalized(manager);
        contactPerson = normalized(contactPerson);
        contactPhone = normalized(contactPhone);
        contactEmail = normalized(contactEmail);
        flags = normalizedFlags(flags);
    }

    private static String normalized(String value)
    {
        if (value == null)
        {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizedUpper(String value)
    {
        String normalized = normalized(value);
        return normalized == null ? null : normalized.toUpperCase(Locale.ROOT);
    }

    private static List<String> normalizedFlags(List<String> values)
    {
        if (values == null)
        {
            return null;
        }
        List<String> normalized = values.stream()
                .map(ImportClientRowRequest::normalized)
                .filter(Objects::nonNull)
                .toList();
        return normalized.isEmpty() ? null : normalized;
    }
}

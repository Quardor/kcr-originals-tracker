package ru.quard0r.kcrbackend.imports.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.ClientType;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

@Builder
public record ClientUpsertCommand(
        String kcrCode,
        String inn,
        String kpp,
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

    public ClientUpsertCommand {
        clientTypes = clientTypes == null ? Set.of() : clientTypes;
    }
}

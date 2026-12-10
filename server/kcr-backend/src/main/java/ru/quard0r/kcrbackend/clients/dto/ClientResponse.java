package ru.quard0r.kcrbackend.clients.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.snapshots.NewcomerPolicy;

@Builder
public record ClientResponse(
        Long id,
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
        LocalDate workStartDate,
        boolean isNewcomer,
        WorkStage stage,
        Long assigneeId,
        String assigneeDisplayName,
        LocalDate nextContactAt,
        Instant createdAt) {
    public static ClientResponse from(Client client, LocalDate today) {
        return ClientResponse.builder()
                .id(client.getId())
                .kcrCode(client.getKcrCode())
                .inn(client.getInn())
                .kpp(client.getKpp())
                .organizationName(client.getOrganizationName())
                .internalId(client.getInternalId())
                .clientTypes(Set.copyOf(client.getTypes()))
                .kcrActive(client.getKcrActive())
                .kcrBlocked(client.getKcrBlocked())
                .tariff(client.getTariff())
                .ekbTravelTime(client.getEkbTravelTime())
                .manager(client.getManager())
                .flags(client.getFlags())
                .contactPerson(client.getContactPerson())
                .contactPhone(client.getContactPhone())
                .contactEmail(client.getContactEmail())
                .workStartDate(client.getWorkStartDate())
                .isNewcomer(NewcomerPolicy.isAutoNewcomer(client.getWorkStartDate(), today))
                .stage(client.getStage())
                .assigneeId(
                        client.getAssignee() == null
                                ? null
                                : client.getAssignee().getId())
                .assigneeDisplayName(
                        client.getAssignee() == null
                                ? null
                                : client.getAssignee().getDisplayName())
                .nextContactAt(client.getNextContactAt())
                .createdAt(client.getCreatedAt())
                .build();
    }
}

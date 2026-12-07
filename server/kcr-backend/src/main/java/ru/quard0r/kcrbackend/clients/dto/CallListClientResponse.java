package ru.quard0r.kcrbackend.clients.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.snapshots.dto.ClientDebtInfo;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

@Builder
public record CallListClientResponse(
        Long clientId,
        String kcrCode,
        String inn,
        String kpp,
        String organizationName,
        Set<ClientType> clientTypes,
        WorkStage stage,
        Long assigneeId,
        String assigneeDisplayName,
        LocalDate nextContactAt,
        Integer totalDocuments,
        Integer notTransferredDocuments,
        Double percentNotTransferred,
        DynamicsCategory dynamicsCategory,
        Integer previousNotTransferred,
        String reportingPeriod,
        LocalDate snapshotDate,
        Instant addedAt,
        String addedByDisplayName
) {
    public static CallListClientResponse from(Client client, ClientDebtInfo debtInfo,
                                              Instant addedAt, String addedByDisplayName)
    {
        return CallListClientResponse.builder()
                .clientId(client.getId())
                .kcrCode(client.getKcrCode())
                .inn(client.getInn())
                .kpp(client.getKpp())
                .organizationName(client.getOrganizationName())
                .clientTypes(Set.copyOf(client.getTypes()))
                .stage(client.getStage())
                .assigneeId(client.getAssignee() != null ? client.getAssignee().getId() : null)
                .assigneeDisplayName(client.getAssignee() != null ? client.getAssignee().getDisplayName() : null)
                .nextContactAt(client.getNextContactAt())
                .totalDocuments(debtInfo != null ? debtInfo.totalDocuments() : null)
                .notTransferredDocuments(debtInfo != null ? debtInfo.notTransferredDocuments() : 0)
                .percentNotTransferred(debtInfo != null ? debtInfo.percentNotTransferred() : null)
                .dynamicsCategory(debtInfo != null ? debtInfo.dynamicsCategory() : null)
                .previousNotTransferred(debtInfo != null ? debtInfo.previousNotTransferred() : null)
                .reportingPeriod(debtInfo != null ? debtInfo.reportingPeriod() : null)
                .snapshotDate(debtInfo != null ? debtInfo.snapshotDate() : null)
                .addedAt(addedAt)
                .addedByDisplayName(addedByDisplayName)
                .build();
    }
}

package ru.quard0r.kcrbackend.analytics.dto;

import java.time.LocalDate;
import lombok.Builder;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;

@Builder
public record TopDebtItem(
        String kcrCode,
        String organizationName,
        String assigneeDisplayName,
        String reportingPeriod,
        LocalDate snapshotDate,
        int notTransferredDocuments,
        Integer totalDocuments,
        Double percentNotTransferred) {
    public static TopDebtItem from(Client client, DocumentTransferSnapshot snapshot, double percentNotTransferred) {
        return TopDebtItem.builder()
                .kcrCode(client.getKcrCode())
                .organizationName(client.getOrganizationName())
                .assigneeDisplayName(
                        client.getAssignee() == null
                                ? null
                                : client.getAssignee().getDisplayName())
                .reportingPeriod(snapshot.getReportingPeriod())
                .snapshotDate(snapshot.getSnapshotDate())
                .notTransferredDocuments(snapshot.getNotTransferredDocuments())
                .totalDocuments(snapshot.getTotalDocuments())
                .percentNotTransferred(percentNotTransferred)
                .build();
    }
}

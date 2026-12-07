package ru.quard0r.kcrbackend.clients.events.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.clients.events.Claim;
import ru.quard0r.kcrbackend.clients.events.ClaimStatus;
import ru.quard0r.kcrbackend.clients.model.Client;

import java.time.LocalDate;

@Builder
public record ClaimListItemResponse(
        Long claimId,
        Long clientId,
        String kcrCode,
        String clientName,
        String number,
        LocalDate claimDate,
        String incidentNumber,
        ClaimStatus status,
        LocalDate receivedByClientAt
) {
    public static ClaimListItemResponse from(Claim claim, Client client) {
        return ClaimListItemResponse.builder()
                .claimId(claim.getId())
                .clientId(client.getId())
                .kcrCode(client.getKcrCode())
                .clientName(client.getOrganizationName())
                .number(claim.getNumber())
                .claimDate(claim.getClaimDate())
                .incidentNumber(claim.getIncidentNumber())
                .status(claim.getStatus())
                .receivedByClientAt(claim.getReceivedByClientAt())
                .build();
    }
}

package ru.quard0r.kcrbackend.clients.dto;

import lombok.Builder;
import ru.quard0r.kcrbackend.snapshots.dto.SnapshotResponse;

import java.util.List;

@Builder
public record ClientsOverviewResponse(
        List<ClientResponse> clients,
        List<SnapshotResponse> snapshots)
{
    public static ClientsOverviewResponse from(List<ClientResponse> clients, List<SnapshotResponse> snapshots) {
        return ClientsOverviewResponse.builder()
                .clients(clients)
                .snapshots(snapshots)
                .build();
    }
}

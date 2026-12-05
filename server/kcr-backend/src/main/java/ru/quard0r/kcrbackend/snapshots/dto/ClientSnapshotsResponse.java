package ru.quard0r.kcrbackend.snapshots.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record ClientSnapshotsResponse(
        Long clientId,
        List<SnapshotResponse> snapshots
) {
}

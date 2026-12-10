package ru.quard0r.kcrbackend.snapshots.dto;

import java.util.List;
import lombok.Builder;

@Builder
public record ClientSnapshotsResponse(Long clientId, List<SnapshotResponse> snapshots) {}

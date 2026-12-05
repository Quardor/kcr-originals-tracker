package ru.quard0r.kcrbackend.snapshots;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.dto.ClientSnapshotsResponse;
import ru.quard0r.kcrbackend.snapshots.dto.SnapshotResponse;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SnapshotQueryService
{

    private static final int MAX_CLIENT_IDS_PER_REQUEST = 500;

    private final DocumentTransferSnapshotRepository snapshotRepository;

    @Transactional(readOnly = true)
    public List<ClientSnapshotsResponse> getSnapshots(List<Long> clientIds, LocalDate from, LocalDate to)
    {
        if (clientIds == null || clientIds.isEmpty() || clientIds.size() > MAX_CLIENT_IDS_PER_REQUEST)
        {
            throw new DomainException(ErrorCode.VALIDATION_FAILED);
        }
        if (from != null && to != null && from.isAfter(to))
        {
            throw new DomainException(ErrorCode.VALIDATION_FAILED);
        }
        List<DocumentTransferSnapshot> snapshots = loadSnapshots(clientIds, from, to);
        return groupByClient(snapshots);
    }

    private List<DocumentTransferSnapshot> loadSnapshots(List<Long> clientIds, LocalDate from, LocalDate to)
    {
        if (from == null && to == null)
        {
            return snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(clientIds);
        }
        if (from == null)
        {
            return snapshotRepository
                    .findByClientIdInAndSnapshotDateLessThanEqualOrderByClientIdAscSnapshotDateAscIdAsc(
                            clientIds, to);
        }
        if (to == null)
        {
            return snapshotRepository
                    .findByClientIdInAndSnapshotDateGreaterThanEqualOrderByClientIdAscSnapshotDateAscIdAsc(
                            clientIds, from);
        }
        return snapshotRepository
                .findByClientIdInAndSnapshotDateBetweenOrderByClientIdAscSnapshotDateAscIdAsc(clientIds, from, to);
    }

    private List<ClientSnapshotsResponse> groupByClient(List<DocumentTransferSnapshot> snapshots)
    {
        Map<Long, List<SnapshotResponse>> snapshotsByClient = new LinkedHashMap<>();
        for (DocumentTransferSnapshot snapshot : snapshots)
        {
            Long clientId = snapshot.getClient().getId();
            snapshotsByClient
                    .computeIfAbsent(clientId, key -> new ArrayList<>())
                    .add(SnapshotResponse.from(snapshot, clientId));
        }
        return snapshotsByClient.entrySet().stream()
                .map(entry -> ClientSnapshotsResponse.builder()
                        .clientId(entry.getKey())
                        .snapshots(entry.getValue())
                        .build())
                .toList();
    }
}

package ru.quard0r.kcrbackend.clients;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.dto.TakenInWorkItemResponse;
import ru.quard0r.kcrbackend.clients.dto.TakenInWorkResponse;
import ru.quard0r.kcrbackend.clients.events.ClaimRepository;
import ru.quard0r.kcrbackend.clients.events.ClaimStatus;
import ru.quard0r.kcrbackend.clients.events.ClientEvent;
import ru.quard0r.kcrbackend.clients.events.ClientEventRepository;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.snapshots.DynamicsService;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class TakenInWorkService {

    private static final Set<ClaimStatus> OPEN_CLAIM_STATUSES =
            EnumSet.of(ClaimStatus.NEW, ClaimStatus.SENT, ClaimStatus.RECEIVED);
    private static final Set<WorkStage> IDLE_STAGES =
            EnumSet.of(WorkStage.NOT_IN_WORK, WorkStage.IN_POOL);

    private final ClientEventRepository eventRepository;
    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository snapshotRepository;
    private final ClaimRepository claimRepository;
    private final ZoneId businessZone;

    public TakenInWorkService(ClientEventRepository eventRepository,
                              ClientRepository clientRepository,
                              DocumentTransferSnapshotRepository snapshotRepository,
                              ClaimRepository claimRepository,
                              @Value("${app.business-zone:Europe/Moscow}") String businessZone)
    {
        this.eventRepository = eventRepository;
        this.clientRepository = clientRepository;
        this.snapshotRepository = snapshotRepository;
        this.claimRepository = claimRepository;
        this.businessZone = ZoneId.of(businessZone);
    }

    @Transactional(readOnly = true)
    public TakenInWorkResponse findTakenInWork(LocalDate from, LocalDate to, int limit)
    {
        List<ClientEvent> takeEvents = eventRepository.findTakeEventsByCreatedAtRange(
                ClientEventType.ASSIGNEE_CHANGED,
                ClientService.TAKE_COMMENT_PREFIX,
                startOfDay(from),
                endExclusive(to));
        Map<Long, ClientEvent> latestTakeEventByClientId = new LinkedHashMap<>();
        for (ClientEvent event : takeEvents)
        {
            latestTakeEventByClientId.putIfAbsent(event.getClient().getId(), event);
        }

        List<Long> listedClientIds = latestTakeEventByClientId.keySet().stream()
                .limit(limit)
                .toList();
        if (listedClientIds.isEmpty())
        {
            return TakenInWorkResponse.builder()
                    .total(latestTakeEventByClientId.size())
                    .items(List.of())
                    .build();
        }

        Map<Long, Client> clientsById = clientRepository.findAllByIdWithAssignee(listedClientIds).stream()
                .collect(Collectors.toMap(Client::getId, client -> client));
        Map<Long, Double> latestPercentByClientId = latestPercentByClientId(listedClientIds);
        Map<Long, Long> openClaimsByClientId = openClaimsCountByClientId(listedClientIds);

        List<TakenInWorkItemResponse> items = new ArrayList<>(listedClientIds.size());
        for (Long clientId : listedClientIds)
        {
            Client client = clientsById.get(clientId);
            ClientEvent takeEvent = latestTakeEventByClientId.get(clientId);
            items.add(TakenInWorkItemResponse.builder()
                    .clientId(clientId)
                    .kcrCode(client.getKcrCode())
                    .clientName(client.getOrganizationName())
                    .inn(client.getInn())
                    .takenAt(takeEvent.getCreatedAt())
                    .takenBy(takeEvent.getAuthor().getDisplayName())
                    .stage(client.getStage())
                    .assigneeName(client.getAssignee() == null ? null : client.getAssignee().getDisplayName())
                    .inWork(isInWork(client))
                    .currentUntransferredPercent(latestPercentByClientId.get(clientId))
                    .openClaimsCount(openClaimsByClientId.getOrDefault(clientId, 0L))
                    .build());
        }
        return TakenInWorkResponse.builder()
                .total(latestTakeEventByClientId.size())
                .items(items)
                .build();
    }

    private Instant startOfDay(LocalDate from)
    {
        return from == null ? null : from.atStartOfDay(businessZone).toInstant();
    }

    private Instant endExclusive(LocalDate to)
    {
        return to == null ? null : to.plusDays(1).atStartOfDay(businessZone).toInstant();
    }

    private boolean isInWork(Client client)
    {
        return client.getAssignee() != null || !IDLE_STAGES.contains(client.getStage());
    }

    private Map<Long, Double> latestPercentByClientId(List<Long> clientIds)
    {
        Map<Long, Double> percentByClientId = new LinkedHashMap<>();
        List<DocumentTransferSnapshot> snapshots = snapshotRepository
                .findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(clientIds);
        for (DocumentTransferSnapshot snapshot : snapshots)
        {
            percentByClientId.put(snapshot.getClient().getId(), DynamicsService.calculatePercent(
                    snapshot.getTotalDocuments(), snapshot.getNotTransferredDocuments()));
        }
        return percentByClientId;
    }

    private Map<Long, Long> openClaimsCountByClientId(List<Long> clientIds)
    {
        return claimRepository.countByClientIdInAndStatusInGroupByClientId(clientIds, OPEN_CLAIM_STATUSES)
                .stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
    }
}

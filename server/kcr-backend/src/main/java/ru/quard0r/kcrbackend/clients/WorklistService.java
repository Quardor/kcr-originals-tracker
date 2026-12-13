package ru.quard0r.kcrbackend.clients;

import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.dto.CallListClientResponse;
import ru.quard0r.kcrbackend.clients.dto.CallListSummaryResponse;
import ru.quard0r.kcrbackend.clients.dto.WorklistFilterRequest;
import ru.quard0r.kcrbackend.clients.events.ClientEventService;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.CallListItem;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.CallListItemRepository;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.snapshots.DynamicsService;
import ru.quard0r.kcrbackend.snapshots.dto.ClientDebtInfo;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.User;

@Service
@RequiredArgsConstructor
public class WorklistService {
    private static final int SNAPSHOT_BATCH_SIZE = 1000;

    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository snapshotRepository;
    private final CallListItemRepository callListItemRepository;
    private final DynamicsService dynamicsService;
    private final ClientEventService eventService;
    private final BusinessDateService businessDateService;

    @Transactional(readOnly = true)
    public List<CallListClientResponse> previewCallList(WorklistFilterRequest request) {
        List<Client> clients = fetchFilteredClients(request);
        if (clients.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClientId = loadSnapshotsByClientId(clientIdsOf(clients));

        List<CallListClientResponse> result = new ArrayList<>(clients.size());
        for (Client client : clients) {
            result.add(CallListClientResponse.from(client, debtInfoOf(client, snapshotsByClientId), null, null));
        }

        sortByDebt(result);
        return result;
    }

    @Transactional
    public CallListSummaryResponse generateCallList(WorklistFilterRequest request, User admin) {
        List<Client> clients = fetchFilteredClients(request);

        callListItemRepository.deleteAllFast();

        if (clients.isEmpty()) {
            return emptyCallListSummary(0, 0);
        }

        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClientId = loadSnapshotsByClientId(clientIdsOf(clients));

        Map<Long, ClientDebtInfo> debtInfoByClientId = new LinkedHashMap<>();
        for (Client client : clients) {
            debtInfoByClientId.put(client.getId(), debtInfoOf(client, snapshotsByClientId));
        }

        List<Client> orderedClients = new ArrayList<>(clients);
        orderedClients.sort(Comparator.comparingInt(
                        (Client c) -> -debtInfoByClientId.get(c.getId()).notTransferredDocuments())
                .thenComparingDouble(c -> {
                    Double pct = debtInfoByClientId.get(c.getId()).percentNotTransferred();
                    return pct == null ? Double.MIN_VALUE : -pct;
                }));

        Instant now = Instant.now();
        List<CallListItem> itemsToSave = new ArrayList<>(orderedClients.size());
        List<CallListClientResponse> responseClients = new ArrayList<>(orderedClients.size());

        for (int i = 0; i < orderedClients.size(); i++) {
            Client client = orderedClients.get(i);
            ClientDebtInfo debtInfo = debtInfoByClientId.get(client.getId());

            if (client.getStage() == WorkStage.NOT_IN_WORK) {
                client.setStage(WorkStage.IN_POOL);
                clientRepository.save(client);
                eventService.record(
                        client, admin, ClientEventType.STAGE_CHANGED, "Included in call list (common pool)");
            }

            itemsToSave.add(CallListItem.builder()
                    .client(client)
                    .createdBy(admin)
                    .createdAt(now)
                    .position(i)
                    .build());

            responseClients.add(CallListClientResponse.from(client, debtInfo, now, admin.getDisplayName()));
        }

        callListItemRepository.saveAll(itemsToSave);

        return CallListSummaryResponse.builder()
                .totalClients(responseClients.size())
                .inWorkCount(callListItemRepository.countByClientAssigneeNotNull())
                .updatedAt(now)
                .updatedByDisplayName(admin.getDisplayName())
                .clients(responseClients)
                .page(0)
                .size(responseClients.size())
                .totalElements(responseClients.size())
                .totalPages(1)
                .build();
    }

    @Transactional(readOnly = true)
    public CallListSummaryResponse getCallList(Pageable pageable) {
        Page<CallListItem> items = callListItemRepository.findAllWithClientsOrderByPositionAsc(pageable);
        if (items.getTotalElements() == 0) {
            return emptyCallListSummary(pageable.getPageNumber(), pageable.getPageSize());
        }

        List<CallListItem> pageItems = items.getContent();
        CallListItem first = pageItems.isEmpty()
                ? callListItemRepository
                        .findAllWithClientsOrderByPositionAsc(PageRequest.of(0, 1))
                        .getContent()
                        .get(0)
                : pageItems.get(0);

        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClientId = loadSnapshotsByClientId(
                pageItems.stream().map(item -> item.getClient().getId()).toList());

        List<CallListClientResponse> responseClients = new ArrayList<>(pageItems.size());
        for (CallListItem item : pageItems) {
            Client client = item.getClient();
            responseClients.add(CallListClientResponse.from(
                    client,
                    debtInfoOf(client, snapshotsByClientId),
                    item.getCreatedAt(),
                    item.getCreatedBy().getDisplayName()));
        }

        return CallListSummaryResponse.builder()
                .totalClients((int) items.getTotalElements())
                .inWorkCount(callListItemRepository.countByClientAssigneeNotNull())
                .updatedAt(first.getCreatedAt())
                .updatedByDisplayName(first.getCreatedBy().getDisplayName())
                .clients(responseClients)
                .page(items.getNumber())
                .size(items.getSize())
                .totalElements(items.getTotalElements())
                .totalPages(items.getTotalPages())
                .build();
    }

    @Transactional
    public void clearCallList(User admin) {
        callListItemRepository.deleteAllFast();
    }

    private List<Client> fetchFilteredClients(WorklistFilterRequest request) {
        Specification<Client> spec = (root, query, cb) -> cb.conjunction();

        if (request.clientType() != null) {
            spec = spec.and(ClientTypeFilters.anyOf(List.of(request.clientType()), businessDateService.today()));
        }
        if (request.clientTypes() != null && !request.clientTypes().isEmpty()) {
            spec = spec.and(ClientTypeFilters.anyOf(request.clientTypes(), businessDateService.today()));
        }
        if (request.excludeClientTypes() != null
                && !request.excludeClientTypes().isEmpty()) {
            spec = spec.and(ClientTypeFilters.noneOf(request.excludeClientTypes(), businessDateService.today()));
        }
        if (request.inWork() != null) {
            spec = spec.and((root, query, cb) -> {
                Predicate inWork = cb.or(
                        cb.isNotNull(root.get("assignee")),
                        cb.not(root.get("stage").in(WorkStage.NOT_IN_WORK, WorkStage.IN_POOL)));
                return Boolean.TRUE.equals(request.inWork()) ? inWork : cb.not(inWork);
            });
        }
        if (request.assigned() != null) {
            spec = spec.and((root, query, cb) -> Boolean.TRUE.equals(request.assigned())
                    ? cb.isNotNull(root.get("assignee"))
                    : cb.isNull(root.get("assignee")));
        }
        if (request.nextContactOverdue() != null) {
            LocalDate businessToday = businessDateService.today();
            spec = spec.and((root, query, cb) -> {
                Predicate overdue = cb.and(
                        cb.isNotNull(root.get("nextContactAt")),
                        cb.lessThanOrEqualTo(root.get("nextContactAt"), businessToday));
                return Boolean.TRUE.equals(request.nextContactOverdue())
                        ? overdue
                        : cb.or(
                                cb.isNull(root.get("nextContactAt")),
                                cb.greaterThan(root.get("nextContactAt"), businessToday));
            });
        }
        if (request.search() != null && !request.search().isBlank()) {
            String pattern = likePattern(request.search());
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("kcrCode")), pattern, '\\'),
                    cb.like(cb.lower(root.get("inn")), pattern, '\\'),
                    cb.like(cb.lower(root.get("organizationName")), pattern, '\\')));
        }
        if (request.clientIds() != null && !request.clientIds().isEmpty()) {
            spec = spec.and((root, query, cb) -> root.get("id").in(request.clientIds()));
        }
        spec = spec.and(DebtFilters.matching(request));

        List<Long> clientIds =
                clientRepository.findAll(spec).stream().map(Client::getId).toList();
        return clientsWithAssigneeInIdOrder(clientIds);
    }

    private List<Client> clientsWithAssigneeInIdOrder(List<Long> clientIds) {
        if (clientIds.isEmpty()) {
            return List.of();
        }
        Map<Long, Client> clientsById = clientRepository.findAllByIdWithAssignee(clientIds).stream()
                .collect(Collectors.toMap(Client::getId, Function.identity()));
        return clientIds.stream().map(clientsById::get).filter(Objects::nonNull).toList();
    }

    private static List<Long> clientIdsOf(List<Client> clients) {
        return clients.stream().map(Client::getId).toList();
    }

    private ClientDebtInfo debtInfoOf(Client client, Map<Long, List<DocumentTransferSnapshot>> snapshotsByClientId) {
        return dynamicsService.getClientDebtInfo(
                client, snapshotsByClientId.getOrDefault(client.getId(), Collections.emptyList()));
    }

    private Map<Long, List<DocumentTransferSnapshot>> loadSnapshotsByClientId(List<Long> clientIds) {
        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClientId = new LinkedHashMap<>();
        for (int from = 0; from < clientIds.size(); from += SNAPSHOT_BATCH_SIZE) {
            List<Long> batch = clientIds.subList(from, Math.min(from + SNAPSHOT_BATCH_SIZE, clientIds.size()));
            for (DocumentTransferSnapshot snapshot : snapshotRepository.findByClientIdIn(batch)) {
                snapshotsByClientId
                        .computeIfAbsent(snapshot.getClient().getId(), ignored -> new ArrayList<>())
                        .add(snapshot);
            }
        }
        return snapshotsByClientId;
    }

    private static String likePattern(String search) {
        String escaped = search.trim()
                .toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private static void sortByDebt(List<CallListClientResponse> list) {
        list.sort(Comparator.comparing(CallListClientResponse::notTransferredDocuments, Comparator.reverseOrder())
                .thenComparing(
                        CallListClientResponse::percentNotTransferred,
                        Comparator.nullsLast(Comparator.reverseOrder())));
    }

    private static CallListSummaryResponse emptyCallListSummary(int page, int size) {
        return CallListSummaryResponse.builder()
                .totalClients(0)
                .inWorkCount(0)
                .updatedAt(null)
                .updatedByDisplayName(null)
                .clients(Collections.emptyList())
                .page(page)
                .size(size)
                .totalElements(0)
                .totalPages(0)
                .build();
    }
}

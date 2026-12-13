package ru.quard0r.kcrbackend.imports;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import ru.quard0r.kcrbackend.clients.events.ClientEvent;
import ru.quard0r.kcrbackend.clients.events.ClientEventRepository;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.imports.dto.SnapshotCreateCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;
import ru.quard0r.kcrbackend.imports.parser.SnapshotExcelParser;
import ru.quard0r.kcrbackend.snapshots.DynamicsService;
import ru.quard0r.kcrbackend.snapshots.NewcomerPolicy;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.User;

@Slf4j
@Service
@RequiredArgsConstructor
public class SnapshotImportService {

    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository snapshotRepository;
    private final ClientEventRepository eventRepository;
    private final DynamicsService dynamicsService;
    private final SnapshotExcelParser parser = new SnapshotExcelParser();

    public ParseResult<SnapshotCreateCommand> parse(
            MultipartFile file, LocalDate snapshotDate, String reportingPeriod) {
        if (file == null || file.isEmpty()) {
            throw new DomainException(ErrorCode.IMPORT_FILE_REQUIRED);
        }
        if (reportingPeriod == null || reportingPeriod.isBlank()) {
            throw new DomainException(ErrorCode.INVALID_REQUEST_PARAMETER);
        }
        ParseResult<SnapshotCreateCommand> result;
        try {
            result = parser.parse(file.getInputStream(), snapshotDate, reportingPeriod);
        } catch (IOException | RuntimeException e) {
            log.warn("Snapshot import file rejected: {}", e.toString());
            log.debug("Snapshot import file parsing failure", e);
            throw new DomainException(ErrorCode.IMPORT_FILE_UNREADABLE);
        }
        if (!result.getSkippedSheets().isEmpty()) {
            throw new DomainException(ErrorCode.IMPORT_SINGLE_SHEET_REQUIRED);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public SnapshotImportPlan plan(List<SnapshotCreateCommand> commands) {
        Map<String, Client> clients = loadClients(commands);
        List<SnapshotCreateCommand> matched = commands.stream()
                .filter(command -> clients.containsKey(command.kcrCode()))
                .toList();
        List<Long> matchedClientIds = matched.stream()
                .map(command -> clients.get(command.kcrCode()).getId())
                .distinct()
                .toList();
        Map<Long, List<DocumentTransferSnapshot>> historyByClientId = loadHistory(matchedClientIds);
        List<SnapshotRowPlan> rows = new ArrayList<>(commands.size());
        for (SnapshotCreateCommand command : commands) {
            Client client = clients.get(command.kcrCode());
            if (client == null) {
                rows.add(new SnapshotRowPlan(command, ImportRowAction.UNMATCHED, null, null));
                continue;
            }
            List<DocumentTransferSnapshot> existing = historyByClientId.getOrDefault(client.getId(), List.of());
            rows.add(new SnapshotRowPlan(
                    command, ImportRowAction.CREATE, client, resolveTotalFromHistory(existing, command)));
        }
        return new SnapshotImportPlan(rows);
    }

    @Transactional
    public void apply(SnapshotImportPlan plan, long sessionId, User author) {
        List<SnapshotRowPlan> createRows = plan.rows().stream()
                .filter(row -> row.action() == ImportRowAction.CREATE)
                .toList();
        if (createRows.isEmpty()) {
            return;
        }

        List<Long> clientIds =
                createRows.stream().map(row -> row.target().getId()).distinct().toList();
        Map<Long, List<DocumentTransferSnapshot>> historyByClientId = loadHistory(clientIds);

        Map<Long, List<DocumentTransferSnapshot>> createdSnapshotsByClientId = new LinkedHashMap<>();
        List<DocumentTransferSnapshot> toSave = new ArrayList<>(createRows.size());
        for (SnapshotRowPlan row : createRows) {
            SnapshotCreateCommand command = row.command();
            Client client = row.target();
            DocumentTransferSnapshot snapshot = DocumentTransferSnapshot.builder()
                    .client(client)
                    .reportingPeriod(command.reportingPeriod())
                    .snapshotDate(command.snapshotDate())
                    .totalDocuments(row.resolvedTotal())
                    .notTransferredDocuments(command.notTransferredDocuments())
                    .build();

            createdSnapshotsByClientId
                    .computeIfAbsent(client.getId(), ignored -> new ArrayList<>())
                    .add(snapshot);
            toSave.add(snapshot);
        }

        Map<Long, List<String>> segmentsByClientId = new LinkedHashMap<>();
        List<DocumentTransferSnapshot> toUpdate = new ArrayList<>();
        for (Map.Entry<Long, List<DocumentTransferSnapshot>> entry : createdSnapshotsByClientId.entrySet()) {
            Client client = entry.getValue().get(0).getClient();
            List<DocumentTransferSnapshot> merged =
                    mergedHistory(historyByClientId.getOrDefault(entry.getKey(), List.of()), entry.getValue());
            List<String> changedSegments = new ArrayList<>();
            for (DocumentTransferSnapshot snapshot : merged) {
                Integer previousNotTransferred = dynamicsService.previousNotTransferred(snapshot, merged);
                DynamicsCategory category = dynamicsService.classifySnapshot(
                        snapshot,
                        merged,
                        NewcomerPolicy.startInstant(client.getWorkStartDate(), client.getCreatedAt()));
                if (snapshot.getId() == null) {
                    snapshot.setPreviousNotTransferred(previousNotTransferred);
                    snapshot.setDynamicsCategory(category);
                    String segment = notTransferredSegment(previousNotTransferred, snapshot);
                    if (segment != null) {
                        changedSegments.add(segment);
                    }
                } else if (!Objects.equals(snapshot.getPreviousNotTransferred(), previousNotTransferred)
                        || snapshot.getDynamicsCategory() != category) {
                    snapshot.setPreviousNotTransferred(previousNotTransferred);
                    snapshot.setDynamicsCategory(category);
                    toUpdate.add(snapshot);
                }
            }
            if (!changedSegments.isEmpty()) {
                segmentsByClientId.put(entry.getKey(), changedSegments);
            }
        }

        List<DocumentTransferSnapshot> toPersist = new ArrayList<>(toSave.size() + toUpdate.size());
        toPersist.addAll(toSave);
        toPersist.addAll(toUpdate);
        snapshotRepository.saveAll(toPersist);

        List<ClientEvent> events = new ArrayList<>(segmentsByClientId.size());
        for (Map.Entry<Long, List<String>> entry : segmentsByClientId.entrySet()) {
            Client client =
                    createdSnapshotsByClientId.get(entry.getKey()).get(0).getClient();
            events.add(ClientEvent.builder()
                    .client(client)
                    .author(author)
                    .type(ClientEventType.IMPORT)
                    .comment("Импорт срезов (загрузка №%d): %s"
                            .formatted(sessionId, String.join("; ", entry.getValue())))
                    .build());
        }
        if (!events.isEmpty()) {
            eventRepository.saveAll(events);
        }
    }

    private String notTransferredSegment(Integer previousNotTransferred, DocumentTransferSnapshot snapshot) {
        Integer currentNotTransferred = snapshot.getNotTransferredDocuments();
        if (currentNotTransferred == null || Objects.equals(previousNotTransferred, currentNotTransferred)) {
            return null;
        }
        if (previousNotTransferred == null) {
            return "период «%s», срез %s: не передано %d"
                    .formatted(snapshot.getReportingPeriod(), snapshot.getSnapshotDate(), currentNotTransferred);
        }
        return "период «%s», срез %s: не передано %d → %d"
                .formatted(
                        snapshot.getReportingPeriod(),
                        snapshot.getSnapshotDate(),
                        previousNotTransferred,
                        currentNotTransferred);
    }

    private List<DocumentTransferSnapshot> mergedHistory(
            List<DocumentTransferSnapshot> stored, List<DocumentTransferSnapshot> created) {
        List<DocumentTransferSnapshot> merged = new ArrayList<>(stored.size() + created.size());
        merged.addAll(stored);
        merged.addAll(created);
        merged.sort(DynamicsService.snapshotOrder());
        return merged;
    }

    private Map<String, Client> loadClients(List<SnapshotCreateCommand> commands) {
        if (commands.isEmpty()) {
            return Map.of();
        }
        return clientRepository
                .findByKcrCodeIn(
                        commands.stream().map(SnapshotCreateCommand::kcrCode).toList())
                .stream()
                .collect(Collectors.toMap(Client::getKcrCode, Function.identity()));
    }

    private Map<Long, List<DocumentTransferSnapshot>> loadHistory(List<Long> clientIds) {
        if (clientIds.isEmpty()) {
            return Map.of();
        }
        return snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(clientIds).stream()
                .collect(Collectors.groupingBy(snapshot -> snapshot.getClient().getId()));
    }

    private Integer resolveTotalFromHistory(List<DocumentTransferSnapshot> history, SnapshotCreateCommand command) {
        if (command.totalDocuments() != null) {
            return command.totalDocuments();
        }
        for (int i = history.size() - 1; i >= 0; i--) {
            DocumentTransferSnapshot s = history.get(i);
            if (command.reportingPeriod().equals(s.getReportingPeriod())) {
                return s.getTotalDocuments();
            }
        }
        return null;
    }

    record SnapshotImportPlan(List<SnapshotRowPlan> rows) {}

    record SnapshotRowPlan(
            SnapshotCreateCommand command, ImportRowAction action, Client target, Integer resolvedTotal) {}
}

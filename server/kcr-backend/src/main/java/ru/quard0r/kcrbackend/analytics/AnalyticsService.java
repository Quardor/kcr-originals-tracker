package ru.quard0r.kcrbackend.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsDynamicsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsTotals;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryTotals;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsTopDebtResponse;
import ru.quard0r.kcrbackend.analytics.dto.OperatorRow;
import ru.quard0r.kcrbackend.analytics.dto.TopDebtItem;
import ru.quard0r.kcrbackend.clients.BusinessDateService;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.User;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

@Service
@RequiredArgsConstructor
public class AnalyticsService
{
    private static final int SNAPSHOT_CLIENT_ID_CHUNK_SIZE = 1000;
    private static final int MIN_TOP_DEBT_LIMIT = 1;
    private static final int MAX_TOP_DEBT_LIMIT = 100;
    private static final int PERCENT_SCALE = 2;

    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository snapshotRepository;
    private final BusinessDateService businessDateService;

    @Transactional(readOnly = true)
    public AnalyticsSummaryResponse summary()
    {
        List<Client> clients = loadClients();
        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClient = loadSnapshotsByClient(clients);
        Map<DynamicsCategory, Long> byDynamicsCategory = zeroedCategoryCounts();
        Map<WorkStage, Long> byStage = zeroedStageCounts();
        long withDebt = 0;
        long notTransferredDocuments = 0;
        for (Client client : clients)
        {
            byStage.merge(client.getStage(), 1L, Long::sum);
            DocumentTransferSnapshot latest = latestSnapshot(snapshotsByClient.getOrDefault(client.getId(), List.of()));
            if (latest == null)
            {
                continue;
            }
            if (latest.getDynamicsCategory() != null)
            {
                byDynamicsCategory.merge(latest.getDynamicsCategory(), 1L, Long::sum);
            }
            if (latest.getNotTransferredDocuments() > 0)
            {
                withDebt++;
                notTransferredDocuments += latest.getNotTransferredDocuments();
            }
        }
        AnalyticsSummaryTotals totals =
                new AnalyticsSummaryTotals(clients.size(), withDebt, notTransferredDocuments);
        return AnalyticsSummaryResponse.from(totals, byDynamicsCategory, byStage);
    }

    @Transactional(readOnly = true)
    public AnalyticsDynamicsResponse dynamics()
    {
        List<Client> clients = loadClients();
        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClient = loadSnapshotsByClient(clients);
        Map<String, Map<DynamicsCategory, Long>> countsByPeriod = new HashMap<>();
        Map<String, LocalDate> periodLastSnapshotDate = new HashMap<>();
        for (Client client : clients)
        {
            List<DocumentTransferSnapshot> snapshots = snapshotsByClient.getOrDefault(client.getId(), List.of());
            for (DocumentTransferSnapshot snapshot : snapshots)
            {
                periodLastSnapshotDate.merge(snapshot.getReportingPeriod(), snapshot.getSnapshotDate(),
                        (current, candidate) -> candidate.isAfter(current) ? candidate : current);
            }
            for (DocumentTransferSnapshot snapshot : lastSnapshotPerPeriod(snapshots))
            {
                if (snapshot.getDynamicsCategory() == null)
                {
                    continue;
                }
                countsByPeriod.computeIfAbsent(snapshot.getReportingPeriod(), period -> zeroedCategoryCounts())
                        .merge(snapshot.getDynamicsCategory(), 1L, Long::sum);
            }
        }
        List<String> orderedPeriods = countsByPeriod.keySet().stream()
                .sorted(Comparator
                        .comparing((String period) -> periodLastSnapshotDate.getOrDefault(period, LocalDate.MIN))
                        .thenComparing(Function.identity()))
                .toList();
        List<Map<String, Object>> series = new ArrayList<>();
        for (String period : orderedPeriods)
        {
            Map<DynamicsCategory, Long> counts = countsByPeriod.get(period);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("period", period);
            for (DynamicsCategory category : DynamicsCategory.values())
            {
                row.put(category.name(), counts.get(category));
            }
            series.add(row);
        }
        return AnalyticsDynamicsResponse.from(series);
    }

    @Transactional(readOnly = true)
    public AnalyticsTopDebtResponse topDebt(int limit)
    {
        if (limit < MIN_TOP_DEBT_LIMIT || limit > MAX_TOP_DEBT_LIMIT)
        {
            throw new DomainException(ErrorCode.INVALID_REQUEST_PARAMETER,
                    "limit must be between " + MIN_TOP_DEBT_LIMIT + " and " + MAX_TOP_DEBT_LIMIT);
        }
        List<Client> clients = loadClients();
        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClient = loadSnapshotsByClient(clients);
        List<TopDebtCandidate> candidates = new ArrayList<>();
        for (Client client : clients)
        {
            DocumentTransferSnapshot latest = latestSnapshot(snapshotsByClient.getOrDefault(client.getId(), List.of()));
            if (latest == null || latest.getNotTransferredDocuments() <= 0)
            {
                continue;
            }
            if (latest.getTotalDocuments() == null || latest.getTotalDocuments() <= 0)
            {
                continue;
            }
            double percent = untransferredPercent(latest.getNotTransferredDocuments(), latest.getTotalDocuments());
            candidates.add(new TopDebtCandidate(percent, latest.getNotTransferredDocuments(), client, latest));
        }
        candidates.sort(Comparator.comparing(TopDebtCandidate::percent, Comparator.reverseOrder())
                .thenComparing(TopDebtCandidate::notTransferredDocuments, Comparator.reverseOrder())
                .thenComparing(candidate -> candidate.client().getKcrCode()));
        List<TopDebtItem> items = candidates.stream()
                .limit(limit)
                .map(candidate -> TopDebtItem.from(candidate.client(), candidate.snapshot(), candidate.percent()))
                .toList();
        return AnalyticsTopDebtResponse.from(items);
    }

    @Transactional(readOnly = true)
    public AnalyticsOperatorsResponse operators()
    {
        LocalDate today = businessDateService.today();
        Map<Long, OperatorAccumulator> perOperator = new TreeMap<>();
        long unassignedInPool = 0;
        long unassignedDueToday = 0;
        long dueTodayTotal = 0;
        for (Client client : loadClients())
        {
            boolean dueToday = client.getNextContactAt() != null && !client.getNextContactAt().isAfter(today);
            if (dueToday)
            {
                dueTodayTotal++;
            }
            User assignee = client.getAssignee();
            if (assignee == null)
            {
                if (client.getStage() == WorkStage.IN_POOL)
                {
                    unassignedInPool++;
                }
                if (dueToday)
                {
                    unassignedDueToday++;
                }
                continue;
            }
            perOperator.computeIfAbsent(assignee.getId(),
                            operatorId -> new OperatorAccumulator(assignee.getDisplayName()))
                    .add(dueToday);
        }
        List<OperatorRow> operators = perOperator.entrySet().stream()
                .map(entry -> new OperatorRow(entry.getKey(), entry.getValue().displayName(),
                        entry.getValue().inWork(), entry.getValue().dueToday()))
                .toList();
        long assigned = operators.stream().mapToLong(OperatorRow::inWork).sum();
        AnalyticsOperatorsTotals totals =
                new AnalyticsOperatorsTotals(assigned, unassignedInPool, dueTodayTotal, unassignedDueToday);
        return AnalyticsOperatorsResponse.from(operators, totals);
    }

    private List<Client> loadClients()
    {
        return clientRepository.findAll(Sort.by(Sort.Direction.ASC, "id"));
    }

    private Map<Long, List<DocumentTransferSnapshot>> loadSnapshotsByClient(List<Client> clients)
    {
        Map<Long, List<DocumentTransferSnapshot>> snapshotsByClient = new LinkedHashMap<>();
        for (int start = 0; start < clients.size(); start += SNAPSHOT_CLIENT_ID_CHUNK_SIZE)
        {
            List<Client> chunk = clients.subList(start,
                    Math.min(start + SNAPSHOT_CLIENT_ID_CHUNK_SIZE, clients.size()));
            List<Long> chunkIds = chunk.stream()
                    .map(Client::getId)
                    .toList();
            snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(chunkIds)
                    .forEach(snapshot -> snapshotsByClient
                            .computeIfAbsent(snapshot.getClient().getId(), key -> new ArrayList<>())
                            .add(snapshot));
        }
        return snapshotsByClient;
    }

    private static DocumentTransferSnapshot latestSnapshot(List<DocumentTransferSnapshot> snapshots)
    {
        DocumentTransferSnapshot latest = null;
        for (DocumentTransferSnapshot snapshot : snapshots)
        {
            if (latest == null || isNewer(snapshot, latest))
            {
                latest = snapshot;
            }
        }
        return latest;
    }

    private static List<DocumentTransferSnapshot> lastSnapshotPerPeriod(List<DocumentTransferSnapshot> snapshots)
    {
        Map<String, DocumentTransferSnapshot> lastByPeriod = new HashMap<>();
        for (DocumentTransferSnapshot snapshot : snapshots)
        {
            DocumentTransferSnapshot current = lastByPeriod.get(snapshot.getReportingPeriod());
            if (current == null || isNewer(snapshot, current))
            {
                lastByPeriod.put(snapshot.getReportingPeriod(), snapshot);
            }
        }
        return List.copyOf(lastByPeriod.values());
    }

    private static boolean isNewer(DocumentTransferSnapshot candidate, DocumentTransferSnapshot current)
    {
        if (!candidate.getSnapshotDate().equals(current.getSnapshotDate()))
        {
            return candidate.getSnapshotDate().isAfter(current.getSnapshotDate());
        }
        return candidate.getId() > current.getId();
    }

    private static double untransferredPercent(int notTransferredDocuments, int totalDocuments)
    {
        return BigDecimal.valueOf(notTransferredDocuments)
                .multiply(BigDecimal.valueOf(100L))
                .divide(BigDecimal.valueOf(totalDocuments), PERCENT_SCALE, RoundingMode.HALF_EVEN)
                .doubleValue();
    }

    private static Map<DynamicsCategory, Long> zeroedCategoryCounts()
    {
        Map<DynamicsCategory, Long> counts = new EnumMap<>(DynamicsCategory.class);
        for (DynamicsCategory category : DynamicsCategory.values())
        {
            counts.put(category, 0L);
        }
        return counts;
    }

    private static Map<WorkStage, Long> zeroedStageCounts()
    {
        Map<WorkStage, Long> counts = new EnumMap<>(WorkStage.class);
        for (WorkStage stage : WorkStage.values())
        {
            counts.put(stage, 0L);
        }
        return counts;
    }

    private record TopDebtCandidate(double percent, int notTransferredDocuments, Client client,
                                    DocumentTransferSnapshot snapshot)
    {
    }

    private static final class OperatorAccumulator
    {
        private final String displayName;
        private long inWork;
        private long dueToday;

        private OperatorAccumulator(String displayName)
        {
            this.displayName = displayName;
        }

        private void add(boolean dueToday)
        {
            inWork++;
            if (dueToday)
            {
                this.dueToday++;
            }
        }

        private String displayName()
        {
            return displayName;
        }

        private long inWork()
        {
            return inWork;
        }

        private long dueToday()
        {
            return dueToday;
        }
    }
}

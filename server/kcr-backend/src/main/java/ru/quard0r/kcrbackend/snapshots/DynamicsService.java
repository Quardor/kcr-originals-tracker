package ru.quard0r.kcrbackend.snapshots;

import org.springframework.stereotype.Service;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.snapshots.dto.ClientDebtInfo;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class DynamicsService
{
    private static final int NEWCOMER_MONTHS = 6;

    private static final Comparator<DocumentTransferSnapshot> SNAPSHOT_ORDER =
            Comparator.comparing(DocumentTransferSnapshot::getSnapshotDate)
                    .thenComparing(DocumentTransferSnapshot::getId, Comparator.nullsLast(Comparator.naturalOrder()));

    public DynamicsCategory classifySnapshot(List<DocumentTransferSnapshot> historyWithCurrentLast,
                                             Instant clientCreatedAt)
    {
        if (historyWithCurrentLast == null || historyWithCurrentLast.isEmpty())
        {
            return DynamicsCategory.NO_DEBT;
        }
        DocumentTransferSnapshot current = historyWithCurrentLast.get(historyWithCurrentLast.size() - 1);
        return classifySnapshot(current, historyWithCurrentLast, clientCreatedAt);
    }

    public DynamicsCategory classifySnapshot(DocumentTransferSnapshot current,
                                             List<DocumentTransferSnapshot> history,
                                             Instant clientCreatedAt)
    {
        if (current == null || debtOf(current) == 0)
        {
            return DynamicsCategory.NO_DEBT;
        }

        if (isNewcomer(clientCreatedAt, current.getSnapshotDate()))
        {
            return DynamicsCategory.NEWCOMER_RISK;
        }

        DocumentTransferSnapshot previous = samePeriodPrevious(current, history);
        boolean carriedDebt = hasCarriedDebt(current, history);
        if (previous != null)
        {
            if (debtOf(previous) == 0)
            {
                return DynamicsCategory.REAPPEARED;
            }
            if (debtOf(current) < debtOf(previous))
            {
                return DynamicsCategory.DECREASING;
            }
            return carriedDebt ? DynamicsCategory.PERSISTENT : DynamicsCategory.UNCHANGED_OR_GROWING;
        }
        if (!hasEarlierDebt(current, history))
        {
            return DynamicsCategory.FIRST_OCCURRENCE;
        }
        return carriedDebt ? DynamicsCategory.PERSISTENT : DynamicsCategory.REAPPEARED;
    }

    public Integer previousNotTransferred(DocumentTransferSnapshot current, List<DocumentTransferSnapshot> history)
    {
        DocumentTransferSnapshot previous = samePeriodPrevious(current, history);
        return previous != null ? previous.getNotTransferredDocuments() : null;
    }

    public static Comparator<DocumentTransferSnapshot> snapshotOrder()
    {
        return SNAPSHOT_ORDER;
    }

    public ClientDebtInfo getClientDebtInfo(Client client, List<DocumentTransferSnapshot> snapshots)
    {
        if (snapshots == null || snapshots.isEmpty())
        {
            return ClientDebtInfo.empty();
        }

        List<DocumentTransferSnapshot> sorted = snapshots.stream()
                .sorted(SNAPSHOT_ORDER)
                .toList();

        DocumentTransferSnapshot latest = sorted.get(sorted.size() - 1);
        DynamicsCategory category = classifySnapshot(latest, sorted, client != null ? client.getCreatedAt() : null);

        Double percentNotTransferred = calculatePercent(
                latest.getTotalDocuments(), latest.getNotTransferredDocuments());

        return ClientDebtInfo.builder()
                .totalDocuments(latest.getTotalDocuments())
                .notTransferredDocuments(latest.getNotTransferredDocuments())
                .percentNotTransferred(percentNotTransferred)
                .dynamicsCategory(category)
                .previousNotTransferred(previousNotTransferred(latest, sorted))
                .reportingPeriod(latest.getReportingPeriod())
                .snapshotDate(latest.getSnapshotDate())
                .build();
    }

    public static Double calculatePercent(Integer total, Integer notTransferred)
    {
        if (total == null || total <= 0 || notTransferred == null)
        {
            return null;
        }
        return BigDecimal.valueOf(notTransferred * 100.0)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP)
                .doubleValue();
    }

    public static boolean isNewcomer(Instant clientCreatedAt, LocalDate snapshotDate)
    {
        if (clientCreatedAt == null || snapshotDate == null)
        {
            return false;
        }
        LocalDate createdDate = clientCreatedAt.atZone(ZoneOffset.UTC).toLocalDate();
        return !snapshotDate.isBefore(createdDate) && monthsBetween(createdDate, snapshotDate) < NEWCOMER_MONTHS;
    }

    public static int monthsBetween(LocalDate start, LocalDate end)
    {
        int months = (end.getYear() - start.getYear()) * 12 + (end.getMonthValue() - start.getMonthValue());
        if (end.getDayOfMonth() < start.getDayOfMonth())
        {
            months--;
        }
        return months;
    }

    private DocumentTransferSnapshot samePeriodPrevious(DocumentTransferSnapshot current,
                                                        List<DocumentTransferSnapshot> history)
    {
        DocumentTransferSnapshot previous = null;
        if (history == null)
        {
            return null;
        }
        for (DocumentTransferSnapshot snapshot : history)
        {
            if (isSamePeriod(snapshot, current) && ordersBefore(snapshot, current)
                    && (previous == null || ordersBefore(previous, snapshot)))
            {
                previous = snapshot;
            }
        }
        return previous;
    }

    private boolean isSamePeriod(DocumentTransferSnapshot first, DocumentTransferSnapshot second)
    {
        return first.getReportingPeriod() != null
                && first.getReportingPeriod().equalsIgnoreCase(second.getReportingPeriod());
    }

    private boolean ordersBefore(DocumentTransferSnapshot first, DocumentTransferSnapshot second)
    {
        return SNAPSHOT_ORDER.compare(first, second) < 0;
    }

    private int debtOf(DocumentTransferSnapshot snapshot)
    {
        return snapshot.getNotTransferredDocuments() != null ? snapshot.getNotTransferredDocuments() : 0;
    }

    private boolean hasCarriedDebt(DocumentTransferSnapshot current, List<DocumentTransferSnapshot> history)
    {
        Map<String, DocumentTransferSnapshot> finalStates = new HashMap<>();
        for (DocumentTransferSnapshot snapshot : history)
        {
            if (snapshot == current || isSamePeriod(snapshot, current) || ordersAfter(snapshot, current))
            {
                continue;
            }
            finalStates.merge(periodKey(snapshot), snapshot,
                    (kept, candidate) -> ordersBefore(kept, candidate) ? candidate : kept);
        }
        for (DocumentTransferSnapshot finalState : finalStates.values())
        {
            if (debtOf(finalState) > 0)
            {
                return true;
            }
        }
        return false;
    }

    private boolean hasEarlierDebt(DocumentTransferSnapshot current, List<DocumentTransferSnapshot> history)
    {
        for (DocumentTransferSnapshot snapshot : history)
        {
            if (snapshot != current && ordersBefore(snapshot, current) && debtOf(snapshot) > 0)
            {
                return true;
            }
        }
        return false;
    }

    private boolean ordersAfter(DocumentTransferSnapshot first, DocumentTransferSnapshot second)
    {
        return SNAPSHOT_ORDER.compare(first, second) > 0;
    }

    private String periodKey(DocumentTransferSnapshot snapshot)
    {
        return snapshot.getReportingPeriod() == null
                ? ""
                : snapshot.getReportingPeriod().toLowerCase(Locale.ROOT);
    }
}

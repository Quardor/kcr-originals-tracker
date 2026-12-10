package ru.quard0r.kcrbackend.analytics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import ru.quard0r.kcrbackend.clients.BusinessDateService;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class AnalyticsServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private DocumentTransferSnapshotRepository snapshotRepository;

    @Mock
    private BusinessDateService businessDateService;

    @InjectMocks
    private AnalyticsService analyticsService;

    @Test
    void summaryCountsEveryCategoryAndStageIncludingZeros() {
        Client client = client(1L, "C0001", WorkStage.FIRST_CALL, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(snapshot(
                                11L, client, "2026-11", LocalDate.of(2026, 11, 5), 5, 0, DynamicsCategory.NO_DEBT))));

        var summary = analyticsService.summary();

        assertEquals(1L, summary.totals().clients());
        assertEquals(0L, summary.totals().withDebt());
        assertEquals(0L, summary.totals().notTransferredDocuments());
        assertEquals(
                DynamicsCategory.values().length, summary.byDynamicsCategory().size());
        assertEquals(1L, summary.byDynamicsCategory().get(DynamicsCategory.NO_DEBT));
        for (DynamicsCategory category : DynamicsCategory.values()) {
            if (category != DynamicsCategory.NO_DEBT) {
                assertEquals(0L, summary.byDynamicsCategory().get(category));
            }
        }
        assertEquals(WorkStage.values().length, summary.byStage().size());
        assertEquals(1L, summary.byStage().get(WorkStage.FIRST_CALL));
        for (WorkStage stage : WorkStage.values()) {
            if (stage != WorkStage.FIRST_CALL) {
                assertEquals(0L, summary.byStage().get(stage));
            }
        }
    }

    @Test
    void summaryClientWithoutSnapshotsIsCountedOnlyInStage() {
        Client client = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        stubDirectory(List.of(client), Map.of());

        var summary = analyticsService.summary();

        assertEquals(1L, summary.totals().clients());
        assertEquals(0L, summary.totals().withDebt());
        assertEquals(0L, summary.totals().notTransferredDocuments());
        assertEquals(0L, summary.byDynamicsCategory().get(DynamicsCategory.NO_DEBT));
        assertEquals(1L, summary.byStage().get(WorkStage.IN_POOL));
    }

    @Test
    void summaryDebtIsTakenFromLatestSnapshotOnly() {
        Client client = client(1L, "C0001", WorkStage.RECHECK, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(
                                snapshot(
                                        11L,
                                        client,
                                        "2026-11",
                                        LocalDate.of(2026, 11, 5),
                                        20,
                                        10,
                                        DynamicsCategory.DECREASING),
                                snapshot(
                                        12L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        8,
                                        2,
                                        DynamicsCategory.DECREASING))));

        var summary = analyticsService.summary();

        assertEquals(1L, summary.totals().withDebt());
        assertEquals(2L, summary.totals().notTransferredDocuments());
        assertEquals(1L, summary.byDynamicsCategory().get(DynamicsCategory.DECREASING));
    }

    @Test
    void summaryLatestSnapshotIsChosenByDateThenId() {
        Client client = client(1L, "C0001", WorkStage.RECHECK, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(
                                snapshot(
                                        12L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        8,
                                        0,
                                        DynamicsCategory.NO_DEBT),
                                snapshot(
                                        11L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        8,
                                        5,
                                        DynamicsCategory.DECREASING))));

        var summary = analyticsService.summary();

        assertEquals(0L, summary.totals().withDebt());
        assertEquals(1L, summary.byDynamicsCategory().get(DynamicsCategory.NO_DEBT));
    }

    @Test
    void dynamicsSkipsSnapshotsWithoutSavedCategory() {
        Client client = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(
                                snapshot(10L, client, "2026-10", LocalDate.of(2026, 10, 5), 5, 1, null),
                                snapshot(
                                        11L,
                                        client,
                                        "2026-11",
                                        LocalDate.of(2026, 11, 5),
                                        5,
                                        1,
                                        DynamicsCategory.FIRST_OCCURRENCE))));

        var dynamics = analyticsService.dynamics();

        assertEquals(1, dynamics.series().size());
        assertEquals("2026-11", dynamics.series().get(0).get("period"));
        assertEquals(1L, dynamics.series().get(0).get(DynamicsCategory.FIRST_OCCURRENCE.name()));
        assertEquals(0L, dynamics.series().get(0).get(DynamicsCategory.NO_DEBT.name()));
    }

    @Test
    void dynamicsUsesLastSnapshotOfEachPeriod() {
        Client client = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(
                                snapshot(
                                        11L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 1),
                                        5,
                                        3,
                                        DynamicsCategory.DECREASING),
                                snapshot(
                                        12L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        5,
                                        0,
                                        DynamicsCategory.NO_DEBT))));

        var dynamics = analyticsService.dynamics();

        assertEquals(1, dynamics.series().size());
        assertEquals(0L, dynamics.series().get(0).get(DynamicsCategory.DECREASING.name()));
        assertEquals(1L, dynamics.series().get(0).get(DynamicsCategory.NO_DEBT.name()));
    }

    @Test
    void dynamicsOrdersPeriodsByMaxSnapshotDateThenAlphabetically() {
        Client client = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(
                                snapshot(
                                        11L,
                                        client,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 1),
                                        5,
                                        0,
                                        DynamicsCategory.NO_DEBT),
                                snapshot(
                                        12L,
                                        client,
                                        "2026-10",
                                        LocalDate.of(2026, 12, 15),
                                        5,
                                        1,
                                        DynamicsCategory.PERSISTENT),
                                snapshot(
                                        13L,
                                        client,
                                        "2026-10",
                                        LocalDate.of(2026, 10, 2),
                                        5,
                                        1,
                                        DynamicsCategory.PERSISTENT))));

        var dynamics = analyticsService.dynamics();

        assertEquals(
                List.of("2026-12", "2026-10"),
                dynamics.series().stream().map(row -> row.get("period")).collect(Collectors.toList()));
    }

    @Test
    void topDebtComputesPercentWithHalfEvenRounding() {
        Client client = client(1L, "C0001", WorkStage.RECHECK, null, null);
        stubDirectory(
                List.of(client),
                Map.of(
                        1L,
                        List.of(snapshot(
                                11L,
                                client,
                                "2026-12",
                                LocalDate.of(2026, 12, 5),
                                32,
                                1,
                                DynamicsCategory.PERSISTENT))));

        var topDebt = analyticsService.topDebt(10);

        assertEquals(1, topDebt.items().size());
        assertEquals(3.12, topDebt.items().get(0).percentNotTransferred());
    }

    @Test
    void topDebtSkipsClientsWithoutDebtOrTotalOrSnapshots() {
        Client noSnapshots = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        Client zeroDebt = client(2L, "C0002", WorkStage.IN_POOL, null, null);
        Client noTotal = client(3L, "C0003", WorkStage.IN_POOL, null, null);
        Client debtor = client(4L, "C0004", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(noSnapshots, zeroDebt, noTotal, debtor),
                Map.of(
                        2L,
                                List.of(snapshot(
                                        21L,
                                        zeroDebt,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        5,
                                        0,
                                        DynamicsCategory.NO_DEBT)),
                        3L,
                                List.of(snapshot(
                                        31L,
                                        noTotal,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        null,
                                        3,
                                        DynamicsCategory.PERSISTENT)),
                        4L,
                                List.of(snapshot(
                                        41L,
                                        debtor,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        4,
                                        2,
                                        DynamicsCategory.PERSISTENT))));

        var topDebt = analyticsService.topDebt(10);

        assertEquals(1, topDebt.items().size());
        assertEquals("C0004", topDebt.items().get(0).kcrCode());
        assertEquals(50.0, topDebt.items().get(0).percentNotTransferred());
    }

    @Test
    void topDebtSortsByPercentThenNotTransferredThenKcrCode() {
        Client lowPercentFew = client(1L, "C0003", WorkStage.IN_POOL, null, null);
        Client lowPercentMany = client(2L, "C0002", WorkStage.IN_POOL, null, null);
        Client highPercent = client(3L, "C0001", WorkStage.IN_POOL, null, null);
        Client tieSecond = client(4L, "C0005", WorkStage.IN_POOL, null, null);
        Client tieFirst = client(5L, "C0004", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(lowPercentFew, lowPercentMany, highPercent, tieSecond, tieFirst),
                Map.of(
                        1L,
                                List.of(snapshot(
                                        11L,
                                        lowPercentFew,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        5,
                                        DynamicsCategory.PERSISTENT)),
                        2L,
                                List.of(snapshot(
                                        21L,
                                        lowPercentMany,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        20,
                                        10,
                                        DynamicsCategory.PERSISTENT)),
                        3L,
                                List.of(snapshot(
                                        31L,
                                        highPercent,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        9,
                                        DynamicsCategory.PERSISTENT)),
                        4L,
                                List.of(snapshot(
                                        41L,
                                        tieSecond,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        3,
                                        DynamicsCategory.PERSISTENT)),
                        5L,
                                List.of(snapshot(
                                        51L,
                                        tieFirst,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        3,
                                        DynamicsCategory.PERSISTENT))));

        var topDebt = analyticsService.topDebt(10);

        assertEquals(
                List.of("C0001", "C0002", "C0003", "C0004", "C0005"),
                topDebt.items().stream().map(item -> item.kcrCode()).collect(Collectors.toList()));
    }

    @Test
    void topDebtAppliesLimit() {
        Client first = client(1L, "C0001", WorkStage.IN_POOL, null, null);
        Client second = client(2L, "C0002", WorkStage.IN_POOL, null, null);
        stubDirectory(
                List.of(first, second),
                Map.of(
                        1L,
                                List.of(snapshot(
                                        11L,
                                        first,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        9,
                                        DynamicsCategory.PERSISTENT)),
                        2L,
                                List.of(snapshot(
                                        21L,
                                        second,
                                        "2026-12",
                                        LocalDate.of(2026, 12, 5),
                                        10,
                                        5,
                                        DynamicsCategory.PERSISTENT))));

        var topDebt = analyticsService.topDebt(1);

        assertEquals(1, topDebt.items().size());
        assertEquals("C0001", topDebt.items().get(0).kcrCode());
    }

    @Test
    void topDebtRejectsLimitOutsideAllowedRange() {
        DomainException below = assertThrows(DomainException.class, () -> analyticsService.topDebt(0));
        DomainException above = assertThrows(DomainException.class, () -> analyticsService.topDebt(101));

        assertEquals(ErrorCode.INVALID_REQUEST_PARAMETER, below.getErrorCode());
        assertEquals(ErrorCode.INVALID_REQUEST_PARAMETER, above.getErrorCode());
    }

    @Test
    void operatorsCountsInWorkDueTodayAndUnassignedPool() {
        User operator = user(5L, "Оператор Пять");
        User other = user(6L, "Оператор Шесть");
        Client assignedDue = client(1L, "C0001", WorkStage.FIRST_CALL, operator, LocalDate.of(2026, 12, 1));
        Client assignedNotDue = client(2L, "C0002", WorkStage.FIRST_CALL, operator, LocalDate.of(2999, 1, 1));
        Client assignedOtherDue = client(3L, "C0003", WorkStage.SECOND_CALL, other, TODAY);
        Client unassignedInPoolDue = client(4L, "C0004", WorkStage.IN_POOL, null, LocalDate.of(2026, 11, 30));
        Client unassignedNotInPool = client(5L, "C0005", WorkStage.COMPLETED, null, LocalDate.of(2026, 12, 1));
        stubDirectory(
                List.of(assignedDue, assignedNotDue, assignedOtherDue, unassignedInPoolDue, unassignedNotInPool),
                Map.of());
        when(businessDateService.today()).thenReturn(TODAY);

        var operators = analyticsService.operators();

        assertEquals(2, operators.operators().size());
        assertEquals(5L, operators.operators().get(0).operatorId());
        assertEquals("Оператор Пять", operators.operators().get(0).displayName());
        assertEquals(2L, operators.operators().get(0).inWork());
        assertEquals(1L, operators.operators().get(0).dueToday());
        assertEquals(1L, operators.operators().get(1).inWork());
        assertEquals(1L, operators.operators().get(1).dueToday());
        assertEquals(3L, operators.totals().assigned());
        assertEquals(4L, operators.totals().dueToday());
        assertEquals(1L, operators.totals().unassignedInPool());
        assertEquals(2L, operators.totals().dueTodayUnassigned());
    }

    @Test
    void operatorsSortsByAssigneeIdAndKeepsFirstDisplayName() {
        User later = user(7L, "Первое имя");
        User earlier = user(3L, "Оператор Три");
        Client clientOfLater = client(1L, "C0001", WorkStage.FIRST_CALL, later, null);
        Client clientOfLaterRenamed = client(2L, "C0002", WorkStage.FIRST_CALL, user(7L, "Второе имя"), null);
        Client clientOfEarlier = client(3L, "C0003", WorkStage.FIRST_CALL, earlier, null);
        stubDirectory(List.of(clientOfLater, clientOfLaterRenamed, clientOfEarlier), Map.of());
        when(businessDateService.today()).thenReturn(TODAY);

        var operators = analyticsService.operators();

        assertEquals(
                List.of(3L, 7L),
                operators.operators().stream().map(row -> row.operatorId()).collect(Collectors.toList()));
        assertEquals("Первое имя", operators.operators().get(1).displayName());
        assertEquals(2L, operators.operators().get(1).inWork());
    }

    private void stubDirectory(List<Client> clients, Map<Long, List<DocumentTransferSnapshot>> snapshotsByClient) {
        when(clientRepository.findAll(any(Sort.class))).thenReturn(clients);
        if (snapshotsByClient.isEmpty()) {
            return;
        }
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(any(Collection.class)))
                .thenAnswer(invocation -> {
                    Collection<Long> chunkIds = invocation.getArgument(0);
                    return snapshotsByClient.entrySet().stream()
                            .filter(entry -> chunkIds.contains(entry.getKey()))
                            .flatMap(entry -> entry.getValue().stream())
                            .toList();
                });
    }

    private static Client client(long id, String kcrCode, WorkStage stage, User assignee, LocalDate nextContactAt) {
        return Client.builder()
                .id(id)
                .kcrCode(kcrCode)
                .organizationName("Организация " + kcrCode)
                .stage(stage)
                .assignee(assignee)
                .nextContactAt(nextContactAt)
                .build();
    }

    private static User user(long id, String displayName) {
        return User.builder()
                .id(id)
                .username("user" + id)
                .displayName(displayName)
                .role(Role.OPERATOR)
                .build();
    }

    private static DocumentTransferSnapshot snapshot(
            long id,
            Client client,
            String reportingPeriod,
            LocalDate snapshotDate,
            Integer totalDocuments,
            int notTransferredDocuments,
            DynamicsCategory category) {
        return DocumentTransferSnapshot.builder()
                .id(id)
                .client(client)
                .reportingPeriod(reportingPeriod)
                .snapshotDate(snapshotDate)
                .totalDocuments(totalDocuments)
                .notTransferredDocuments(notTransferredDocuments)
                .dynamicsCategory(category)
                .build();
    }
}

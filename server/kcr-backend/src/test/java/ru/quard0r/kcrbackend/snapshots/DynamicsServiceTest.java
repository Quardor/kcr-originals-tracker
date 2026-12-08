package ru.quard0r.kcrbackend.snapshots;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.snapshots.dto.ClientDebtInfo;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class DynamicsServiceTest
{
    private DynamicsService dynamicsService;

    @BeforeEach
    void setUp()
    {
        dynamicsService = new DynamicsService();
    }

    @Test
    void classify_noDebt_whenNotTransferredIsZero()
    {
        DocumentTransferSnapshot s = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s), null);
        assertEquals(DynamicsCategory.NO_DEBT, category);
    }

    @Test
    void classify_newcomerRisk_whenClientCreatedLessThan6MonthsBeforeSnapshot()
    {
        Instant createdAt = LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(1)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s), createdAt);
        assertEquals(DynamicsCategory.NEWCOMER_RISK, category);
    }

    @Test
    void classify_firstOccurrence_whenNoPriorDebtExisted()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2025-Q4")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.FIRST_OCCURRENCE, category);
    }

    @Test
    void classify_decreasing_whenDebtIsLowerThanPreviousSnapshot()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 5, 15))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.DECREASING, category);
    }

    @Test
    void classify_reappeared_whenDebtExistedWasRepaidAndAppearedAgain()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2025-Q3")
                .snapshotDate(LocalDate.of(2025, 10, 15))
                .totalDocuments(10)
                .notTransferredDocuments(2)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2025-Q3")
                .snapshotDate(LocalDate.of(2025, 11, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot s3 = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(4)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2, s3), oldClientCreatedAt);
        assertEquals(DynamicsCategory.REAPPEARED, category);
    }

    @Test
    void classify_persistent_whenEarlierPeriodDebtNeverShownRepaid()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(10)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot s3 = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q3")
                .snapshotDate(LocalDate.of(2026, 7, 15))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2, s3), oldClientCreatedAt);
        assertEquals(DynamicsCategory.PERSISTENT, category);
    }

    @Test
    void classify_reappeared_whenPriorPeriodFinalStateWasZero()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(10)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 2, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot s3 = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2, s3), oldClientCreatedAt);
        assertEquals(DynamicsCategory.REAPPEARED, category);
    }

    @Test
    void classify_reappeared_whenCycleCompletedWithinSamePeriod()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 2, 15))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.REAPPEARED, category);
    }

    @Test
    void classify_carriedDebtKeepsPersistent_untilSamePeriodDebtDecreases()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(10)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot s3 = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 5, 15))
                .totalDocuments(10)
                .notTransferredDocuments(7)
                .build();
        DocumentTransferSnapshot s4 = DocumentTransferSnapshot.builder()
                .id(4L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 5, 20))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        assertEquals(DynamicsCategory.PERSISTENT,
                dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt));
        assertEquals(DynamicsCategory.PERSISTENT,
                dynamicsService.classifySnapshot(List.of(s1, s2, s3), oldClientCreatedAt));
        assertEquals(DynamicsCategory.DECREASING,
                dynamicsService.classifySnapshot(List.of(s1, s2, s3, s4), oldClientCreatedAt));
    }

    @Test
    void classify_ordersBySnapshotDateRatherThanImportOrder()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot q1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(10)
                .build();
        DocumentTransferSnapshot q2Second = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 5, 15))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        DynamicsCategory importedLast = dynamicsService.classifySnapshot(
                List.of(q2Second, q1), oldClientCreatedAt);
        DynamicsCategory importedFirst = dynamicsService.classifySnapshot(
                List.of(q1, q2Second), oldClientCreatedAt);

        assertEquals(DynamicsCategory.FIRST_OCCURRENCE, importedLast);
        assertEquals(DynamicsCategory.PERSISTENT, importedFirst);
    }

    @Test
    void classify_persistent_whenDebtCarriedOverFromEarlierPeriodWithoutDecreasing()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2025-Q4")
                .snapshotDate(LocalDate.of(2026, 1, 15))
                .totalDocuments(10)
                .notTransferredDocuments(2)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(2)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.PERSISTENT, category);
    }

    @Test
    void classify_unchangedOrGrowing_whenDebtSameOrGrewInSamePeriod()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(2)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 5, 15))
                .totalDocuments(10)
                .notTransferredDocuments(4)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.UNCHANGED_OR_GROWING, category);
    }

    @Test
    void classify_comparesOnlySnapshotsOfSamePeriod_whenPeriodsInterleave()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot q1April = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot q2April = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 4, 20))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot q1May = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 5, 10))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();
        DocumentTransferSnapshot q2May = DocumentTransferSnapshot.builder()
                .id(4L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 5, 20))
                .totalDocuments(10)
                .notTransferredDocuments(7)
                .build();

        DynamicsCategory q2Category = dynamicsService.classifySnapshot(
                List.of(q1April, q2April, q1May, q2May), oldClientCreatedAt);
        DynamicsCategory q1Category = dynamicsService.classifySnapshot(
                List.of(q1April, q2April, q2May, q1May), oldClientCreatedAt);

        assertEquals(DynamicsCategory.REAPPEARED, q2Category);
        assertEquals(DynamicsCategory.DECREASING, q1Category);
    }

    @Test
    void classify_treatsPeriodNamesDifferingOnlyByCaseAsSamePeriod()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-q1")
                .snapshotDate(LocalDate.of(2026, 5, 10))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.DECREASING, category);
    }

    @Test
    void classify_persistent_whenDebtOnlyInPeriodDifferingBeyondCase()
    {
        Instant oldClientCreatedAt = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-q2")
                .snapshotDate(LocalDate.of(2026, 5, 10))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();

        DynamicsCategory category = dynamicsService.classifySnapshot(List.of(s1, s2), oldClientCreatedAt);
        assertEquals(DynamicsCategory.PERSISTENT, category);
    }

    @Test
    void classify_notNewcomer_whenSnapshotDatedBeforeClientCreation()
    {
        Instant createdAt = LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC);
        DocumentTransferSnapshot s = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2025-Q4")
                .snapshotDate(LocalDate.of(2025, 11, 15))
                .totalDocuments(10)
                .notTransferredDocuments(2)
                .build();

        assertFalse(DynamicsService.isNewcomer(createdAt, LocalDate.of(2025, 11, 15)));
        assertEquals(DynamicsCategory.FIRST_OCCURRENCE,
                dynamicsService.classifySnapshot(List.of(s), createdAt));
    }

    @Test
    void getClientDebtInfo_previousNotTransferredComesFromSamePeriodSnapshot()
    {
        Client client = Client.builder()
                .id(100L)
                .kcrCode("ABC12345")
                .createdAt(LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();

        DocumentTransferSnapshot q1April = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot q2April = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 4, 20))
                .totalDocuments(10)
                .notTransferredDocuments(0)
                .build();
        DocumentTransferSnapshot q1May = DocumentTransferSnapshot.builder()
                .id(3L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 5, 10))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();
        DocumentTransferSnapshot q2May = DocumentTransferSnapshot.builder()
                .id(4L)
                .reportingPeriod("2026-Q2")
                .snapshotDate(LocalDate.of(2026, 5, 20))
                .totalDocuments(10)
                .notTransferredDocuments(7)
                .build();

        ClientDebtInfo debtInfo =
                dynamicsService.getClientDebtInfo(client, List.of(q1April, q2April, q1May, q2May));

        assertEquals(0, debtInfo.previousNotTransferred());
        assertEquals(DynamicsCategory.REAPPEARED, debtInfo.dynamicsCategory());
        assertEquals(LocalDate.of(2026, 5, 20), debtInfo.snapshotDate());
    }

    @Test
    void getClientDebtInfo_calculatesCorrectValues()
    {
        Client client = Client.builder()
                .id(100L)
                .kcrCode("ABC12345")
                .createdAt(LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();

        DocumentTransferSnapshot s1 = DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(20)
                .notTransferredDocuments(5)
                .build();
        DocumentTransferSnapshot s2 = DocumentTransferSnapshot.builder()
                .id(2L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 5, 15))
                .totalDocuments(20)
                .notTransferredDocuments(5)
                .build();

        ClientDebtInfo debtInfo = dynamicsService.getClientDebtInfo(client, List.of(s1, s2));

        assertEquals(20, debtInfo.totalDocuments());
        assertEquals(5, debtInfo.notTransferredDocuments());
        assertEquals(25.0, debtInfo.percentNotTransferred());
        assertEquals(5, debtInfo.previousNotTransferred());
        assertEquals(DynamicsCategory.UNCHANGED_OR_GROWING, debtInfo.dynamicsCategory());
    }

    @Test
    void getClientDebtInfo_handlesEmptySnapshots()
    {
        Client client = Client.builder().id(100L).build();
        ClientDebtInfo debtInfo = dynamicsService.getClientDebtInfo(client, List.of());

        assertEquals(0, debtInfo.notTransferredDocuments());
        assertNull(debtInfo.totalDocuments());
        assertEquals(DynamicsCategory.NO_DEBT, debtInfo.dynamicsCategory());
    }

    @Test
    void classify_newcomerRiskWhenWorkStartDateIsFiveMonthsAnd29DaysBeforeSnapshot()
    {
        Client client = Client.builder()
                .id(100L)
                .workStartDate(LocalDate.of(2025, 10, 17))
                .createdAt(LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();
        DocumentTransferSnapshot s = debtSnapshot();

        assertEquals(DynamicsCategory.NEWCOMER_RISK,
                dynamicsService.getClientDebtInfo(client, List.of(s)).dynamicsCategory());
    }

    @Test
    void classify_notNewcomerWhenWorkStartDateIsExactlySixMonthsBeforeSnapshot()
    {
        Client client = Client.builder()
                .id(100L)
                .workStartDate(LocalDate.of(2025, 10, 15))
                .createdAt(LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();
        DocumentTransferSnapshot s = debtSnapshot();

        assertEquals(DynamicsCategory.FIRST_OCCURRENCE,
                dynamicsService.getClientDebtInfo(client, List.of(s)).dynamicsCategory());
        assertFalse(DynamicsService.isNewcomer(
                NewcomerPolicy.startInstant(client.getWorkStartDate(), client.getCreatedAt()),
                LocalDate.of(2026, 4, 15)));
    }

    @Test
    void classify_fallsBackToCreatedAtWhenWorkStartDateMissing()
    {
        Client client = Client.builder()
                .id(100L)
                .createdAt(LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();
        DocumentTransferSnapshot s = debtSnapshot();

        assertEquals(DynamicsCategory.NEWCOMER_RISK,
                dynamicsService.getClientDebtInfo(client, List.of(s)).dynamicsCategory());
    }

    @Test
    void classify_prefersWorkStartDateOverCreated_at()
    {
        Client client = Client.builder()
                .id(100L)
                .workStartDate(LocalDate.of(2020, 1, 1))
                .createdAt(LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC))
                .build();
        DocumentTransferSnapshot s = debtSnapshot();

        assertEquals(DynamicsCategory.FIRST_OCCURRENCE,
                dynamicsService.getClientDebtInfo(client, List.of(s)).dynamicsCategory());
    }

    private DocumentTransferSnapshot debtSnapshot()
    {
        return DocumentTransferSnapshot.builder()
                .id(1L)
                .reportingPeriod("2026-Q1")
                .snapshotDate(LocalDate.of(2026, 4, 15))
                .totalDocuments(10)
                .notTransferredDocuments(1)
                .build();
    }
}

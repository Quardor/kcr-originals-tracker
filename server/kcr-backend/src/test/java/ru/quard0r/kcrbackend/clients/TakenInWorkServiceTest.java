package ru.quard0r.kcrbackend.clients;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.clients.dto.TakenInWorkResponse;
import ru.quard0r.kcrbackend.clients.events.ClaimRepository;
import ru.quard0r.kcrbackend.clients.events.ClaimStatus;
import ru.quard0r.kcrbackend.clients.events.ClientEvent;
import ru.quard0r.kcrbackend.clients.events.ClientEventRepository;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class TakenInWorkServiceTest {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Europe/Moscow");

    @Mock
    private ClientEventRepository eventRepository;

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private DocumentTransferSnapshotRepository snapshotRepository;

    @Mock
    private ClaimRepository claimRepository;

    private TakenInWorkService takenInWorkService;

    @BeforeEach
    void setUp() {
        takenInWorkService = new TakenInWorkService(
                eventRepository, clientRepository, snapshotRepository, claimRepository, "Europe/Moscow");
    }

    private User user(long id, String displayName) {
        return User.builder()
                .id(id)
                .username("user-" + id)
                .displayName(displayName)
                .password("password123")
                .role(Role.OPERATOR)
                .build();
    }

    private Client client(long id, String kcrCode, User assignee, WorkStage stage) {
        return Client.builder()
                .id(id)
                .kcrCode(kcrCode)
                .inn("123456789012")
                .organizationName("Организация " + kcrCode)
                .assignee(assignee)
                .stage(stage)
                .build();
    }

    private ClientEvent takeEvent(Client client, User author, Instant createdAt) {
        return ClientEvent.builder()
                .client(client)
                .author(author)
                .type(ClientEventType.ASSIGNEE_CHANGED)
                .comment(ClientService.TAKE_COMMENT_PREFIX + author.getDisplayName())
                .createdAt(createdAt)
                .build();
    }

    private DocumentTransferSnapshot snapshot(
            Client client, long id, LocalDate snapshotDate, Integer totalDocuments, Integer notTransferred) {
        return DocumentTransferSnapshot.builder()
                .id(id)
                .client(client)
                .reportingPeriod("2026-Q1")
                .snapshotDate(snapshotDate)
                .totalDocuments(totalDocuments)
                .notTransferredDocuments(notTransferred)
                .build();
    }

    @Test
    void findTakenInWork_usesLatestTakeEventPerClient() {
        User operator = user(1, "Оператор Один");
        Client client = client(10, "AAA11111", operator, WorkStage.FIRST_CALL);
        Instant older = Instant.parse("2026-01-04T10:00:00Z");
        Instant latest = Instant.parse("2026-01-05T10:00:00Z");
        when(eventRepository.findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(takeEvent(client, operator, latest), takeEvent(client, operator, older)));
        when(clientRepository.findAllByIdWithAssignee(List.of(10L))).thenReturn(List.of(client));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(10L)))
                .thenReturn(List.of());
        when(claimRepository.countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L)), anyCollection()))
                .thenReturn(List.of());

        TakenInWorkResponse response = takenInWorkService.findTakenInWork(null, null, 200);

        assertEquals(1, response.total());
        assertEquals(latest, response.items().get(0).takenAt());
        assertEquals("Оператор Один", response.items().get(0).takenBy());
    }

    @Test
    void findTakenInWork_sortsItemsByTakenAtDescendingAndAppliesLimit() {
        User operator = user(1, "Оператор Один");
        Client first = client(10, "AAA11111", operator, WorkStage.FIRST_CALL);
        Client second = client(20, "BBB22222", operator, WorkStage.FIRST_CALL);
        Client third = client(30, "CCC33333", operator, WorkStage.FIRST_CALL);
        when(eventRepository.findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(
                        takeEvent(first, operator, Instant.parse("2026-03-03T10:00:00Z")),
                        takeEvent(second, operator, Instant.parse("2026-03-02T10:00:00Z")),
                        takeEvent(third, operator, Instant.parse("2026-03-01T10:00:00Z"))));
        when(clientRepository.findAllByIdWithAssignee(List.of(10L, 20L))).thenReturn(List.of(first, second));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(10L, 20L)))
                .thenReturn(List.of());
        when(claimRepository.countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L, 20L)), anyCollection()))
                .thenReturn(List.of());

        TakenInWorkResponse response = takenInWorkService.findTakenInWork(null, null, 2);

        assertEquals(3, response.total());
        assertEquals(2, response.items().size());
        assertEquals("AAA11111", response.items().get(0).kcrCode());
        assertEquals("BBB22222", response.items().get(1).kcrCode());
    }

    @Test
    void findTakenInWork_passesBusinessZoneDateWindow() {
        when(eventRepository.findTakeEventsByCreatedAtRange(any(), any(), any(), any()))
                .thenReturn(List.of());

        takenInWorkService.findTakenInWork(LocalDate.of(2026, 1, 10), LocalDate.of(2026, 1, 11), 200);

        verify(eventRepository)
                .findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        eq(LocalDate.of(2026, 1, 10).atStartOfDay(BUSINESS_ZONE).toInstant()),
                        eq(LocalDate.of(2026, 1, 12).atStartOfDay(BUSINESS_ZONE).toInstant()));
    }

    @Test
    void findTakenInWork_listsReleasedClientWithCurrentState() {
        User operator = user(1, "Оператор Один");
        Client released = client(10, "AAA11111", null, WorkStage.FIRST_CALL);
        Client idle = client(20, "BBB22222", null, WorkStage.IN_POOL);
        when(eventRepository.findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(
                        takeEvent(released, operator, Instant.parse("2026-02-01T10:00:00Z")),
                        takeEvent(idle, operator, Instant.parse("2026-01-01T10:00:00Z"))));
        when(clientRepository.findAllByIdWithAssignee(List.of(10L, 20L))).thenReturn(List.of(released, idle));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(10L, 20L)))
                .thenReturn(List.of());
        when(claimRepository.countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L, 20L)), anyCollection()))
                .thenReturn(List.of());

        TakenInWorkResponse response = takenInWorkService.findTakenInWork(null, null, 200);

        assertTrue(response.items().get(0).inWork());
        assertNull(response.items().get(0).assigneeName());
        assertEquals(WorkStage.FIRST_CALL, response.items().get(0).stage());
        assertFalse(response.items().get(1).inWork());
        assertNull(response.items().get(1).currentUntransferredPercent());
    }

    @Test
    void findTakenInWork_computesPercentFromLatestSnapshotOnly() {
        User operator = user(1, "Оператор Один");
        Client withHistory = client(10, "AAA11111", operator, WorkStage.FIRST_CALL);
        Client withoutSnapshots = client(20, "BBB22222", operator, WorkStage.FIRST_CALL);
        when(eventRepository.findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(
                        takeEvent(withHistory, operator, Instant.parse("2026-02-01T10:00:00Z")),
                        takeEvent(withoutSnapshots, operator, Instant.parse("2026-01-01T10:00:00Z"))));
        when(clientRepository.findAllByIdWithAssignee(List.of(10L, 20L)))
                .thenReturn(List.of(withHistory, withoutSnapshots));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(10L, 20L)))
                .thenReturn(List.of(
                        snapshot(withHistory, 100L, LocalDate.of(2026, 3, 15), 20, 10),
                        snapshot(withHistory, 101L, LocalDate.of(2026, 4, 15), 20, 0)));
        when(claimRepository.countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L, 20L)), anyCollection()))
                .thenReturn(List.of());

        TakenInWorkResponse response = takenInWorkService.findTakenInWork(null, null, 200);

        assertEquals(0.0, response.items().get(0).currentUntransferredPercent());
        assertNull(response.items().get(1).currentUntransferredPercent());
    }

    @Test
    void findTakenInWork_countsOnlyOpenClaims() {
        User operator = user(1, "Оператор Один");
        Client withClaims = client(10, "AAA11111", operator, WorkStage.FIRST_CALL);
        Client withoutClaims = client(20, "BBB22222", operator, WorkStage.FIRST_CALL);
        when(eventRepository.findTakeEventsByCreatedAtRange(
                        eq(ClientEventType.ASSIGNEE_CHANGED),
                        eq(ClientService.TAKE_COMMENT_PREFIX),
                        isNull(),
                        isNull()))
                .thenReturn(List.of(
                        takeEvent(withClaims, operator, Instant.parse("2026-02-01T10:00:00Z")),
                        takeEvent(withoutClaims, operator, Instant.parse("2026-01-01T10:00:00Z"))));
        when(clientRepository.findAllByIdWithAssignee(List.of(10L, 20L)))
                .thenReturn(List.of(withClaims, withoutClaims));
        when(snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(List.of(10L, 20L)))
                .thenReturn(List.of());
        when(claimRepository.countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L, 20L)), anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[] {10L, 2L}));

        TakenInWorkResponse response = takenInWorkService.findTakenInWork(null, null, 200);

        ArgumentCaptor<Collection<ClaimStatus>> statusesCaptor = ArgumentCaptor.forClass(Collection.class);
        verify(claimRepository)
                .countByClientIdInAndStatusInGroupByClientId(eq(List.of(10L, 20L)), statusesCaptor.capture());
        assertEquals(
                Set.of(ClaimStatus.NEW, ClaimStatus.SENT, ClaimStatus.RECEIVED), Set.copyOf(statusesCaptor.getValue()));
        assertEquals(2, response.items().get(0).openClaimsCount());
        assertEquals(0, response.items().get(1).openClaimsCount());
    }
}

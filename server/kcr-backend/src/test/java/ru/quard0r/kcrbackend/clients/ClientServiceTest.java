package ru.quard0r.kcrbackend.clients;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import ru.quard0r.kcrbackend.clients.dto.AssignmentUpdateRequest;
import ru.quard0r.kcrbackend.clients.dto.ClientCreateRequest;
import ru.quard0r.kcrbackend.clients.dto.ClientResponse;
import ru.quard0r.kcrbackend.clients.dto.ClientUpdateRequest;
import ru.quard0r.kcrbackend.clients.dto.ReleaseByUserRequest;
import ru.quard0r.kcrbackend.clients.dto.ReleaseByUserResponse;
import ru.quard0r.kcrbackend.clients.dto.StageUpdateRequest;
import ru.quard0r.kcrbackend.clients.events.ClientEventService;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.PageResponse;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.snapshots.dto.SnapshotResponse;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;
import ru.quard0r.kcrbackend.users.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
class ClientServiceTest {

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private DocumentTransferSnapshotRepository snapshotRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private ClientEventService eventService;

    @Mock
    private Root<Client> root;

    @Mock
    private CriteriaQuery<?> criteriaQuery;

    @Mock
    private CriteriaBuilder criteriaBuilder;

    @Mock
    private Expression<String> lowerExpression;

    @Mock
    private Predicate predicate;

    @Captor
    private ArgumentCaptor<Specification<Client>> specificationCaptor;

    @Captor
    private ArgumentCaptor<String> likePatternCaptor;

    @Captor
    private ArgumentCaptor<LocalDate> businessDateCaptor;

    private ClientService clientService;

    @BeforeEach
    void createClientService() {
        clientService = new ClientService(
                clientRepository,
                snapshotRepository,
                userRepository,
                eventService,
                new BusinessDateService(Clock.fixed(Instant.EPOCH, ZoneId.of("UTC")), "Europe/Moscow"));
    }

    private Client client() {
        return Client.builder()
                .id(1L)
                .kcrCode("ABC12345")
                .inn("123456789012")
                .organizationName("Organization")
                .build();
    }

    private User user(long id, String username, Role role) {
        return User.builder()
                .id(id)
                .username(username)
                .displayName(username)
                .password("password123")
                .role(role)
                .build();
    }

    @Test
    void getClientReturnsClientResponse() {
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client()));

        ClientResponse response = clientService.getClient(1L);

        assertEquals(1L, response.id());
        assertEquals("ABC12345", response.kcrCode());
        assertEquals("123456789012", response.inn());
        assertEquals("Organization", response.organizationName());
    }

    @Test
    void getClientThrowsForUnknownClient() {
        when(clientRepository.findById(42L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(DomainException.class, () -> clientService.getClient(42L));
        assertEquals(ErrorCode.CLIENT_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void findClientsMapsPageToPageResponse() {
        Page<Client> clients = new PageImpl<>(List.of(client()), PageRequest.of(0, 20), 1);
        when(clientRepository.findAll(ArgumentMatchers.<Specification<Client>>any(), any(Pageable.class)))
                .thenReturn(clients);
        when(clientRepository.findAllByIdWithAssignee(List.of(1L))).thenReturn(List.of(client()));

        PageResponse<ClientResponse> response =
                clientService.findClients("kcr", null, null, null, null, null, null, null, PageRequest.of(0, 20));

        assertEquals(1, response.totalElements());
        assertEquals(1, response.totalPages());
        assertEquals("ABC12345", response.content().get(0).kcrCode());
    }

    @Test
    void findClientsEscapesLikeWildcardsInSearch() {
        Page<Client> clients = new PageImpl<>(List.of(client()), PageRequest.of(0, 20), 1);
        when(clientRepository.findAll(specificationCaptor.capture(), any(Pageable.class)))
                .thenReturn(clients);
        when(clientRepository.findAllByIdWithAssignee(List.of(1L))).thenReturn(List.of(client()));
        when(criteriaBuilder.lower(ArgumentMatchers.<Expression<String>>any())).thenReturn(lowerExpression);
        when(criteriaBuilder.like(
                        ArgumentMatchers.<Expression<String>>any(),
                        likePatternCaptor.capture(),
                        ArgumentMatchers.eq('\\')))
                .thenReturn(predicate);

        clientService.findClients("a_50%", null, null, null, null, null, null, null, PageRequest.of(0, 20));

        specificationCaptor.getValue().toPredicate(root, criteriaQuery, criteriaBuilder);

        assertEquals(List.of("%a\\_50\\%%", "%a\\_50\\%%"), likePatternCaptor.getAllValues());
    }

    @Test
    void findClientsSearchWithoutWildcardsKeepsPlainLikePattern() {
        Page<Client> clients = new PageImpl<>(List.of(client()), PageRequest.of(0, 20), 1);
        when(clientRepository.findAll(specificationCaptor.capture(), any(Pageable.class)))
                .thenReturn(clients);
        when(clientRepository.findAllByIdWithAssignee(List.of(1L))).thenReturn(List.of(client()));
        when(criteriaBuilder.lower(ArgumentMatchers.<Expression<String>>any())).thenReturn(lowerExpression);
        when(criteriaBuilder.like(
                        ArgumentMatchers.<Expression<String>>any(),
                        likePatternCaptor.capture(),
                        ArgumentMatchers.eq('\\')))
                .thenReturn(predicate);

        clientService.findClients("ABC12345", null, null, null, null, null, null, null, PageRequest.of(0, 20));

        specificationCaptor.getValue().toPredicate(root, criteriaQuery, criteriaBuilder);

        assertEquals(List.of("%abc12345%", "%abc12345%"), likePatternCaptor.getAllValues());
    }

    @Test
    void getSnapshotsReturnsDtosWithDerivedPercent() {
        when(clientRepository.existsById(1L)).thenReturn(true);
        DocumentTransferSnapshot snapshot = DocumentTransferSnapshot.builder()
                .id(5L)
                .client(client())
                .reportingPeriod("1 квартал 2026")
                .snapshotDate(LocalDate.of(2026, 4, 10))
                .totalDocuments(10)
                .notTransferredDocuments(3)
                .build();
        when(snapshotRepository.findByClientIdOrderBySnapshotDateAscIdAsc(1L)).thenReturn(List.of(snapshot));

        List<SnapshotResponse> response = clientService.getSnapshots(1L, null);

        assertEquals(1, response.size());
        assertEquals(5L, response.get(0).id());
        assertEquals(1L, response.get(0).clientId());
        assertEquals(30.0, response.get(0).percentNotTransferred());
    }

    @Test
    void getSnapshotsWithoutTotalHasNullPercent() {
        when(clientRepository.existsById(1L)).thenReturn(true);
        DocumentTransferSnapshot snapshot = DocumentTransferSnapshot.builder()
                .id(6L)
                .client(client())
                .reportingPeriod("1 квартал 2026")
                .snapshotDate(LocalDate.of(2026, 4, 20))
                .notTransferredDocuments(1)
                .build();
        when(snapshotRepository.findByClientIdOrderBySnapshotDateAscIdAsc(1L)).thenReturn(List.of(snapshot));

        List<SnapshotResponse> response = clientService.getSnapshots(1L, null);

        assertNull(response.get(0).percentNotTransferred());
    }

    @Test
    void getSnapshotsFiltersByTrimmedReportingPeriod() {
        when(clientRepository.existsById(1L)).thenReturn(true);
        when(snapshotRepository.findByClientIdAndReportingPeriodOrderBySnapshotDateAscIdAsc(1L, "1 квартал 2026"))
                .thenReturn(List.of());

        clientService.getSnapshots(1L, " 1 квартал 2026 ");

        verify(snapshotRepository).findByClientIdAndReportingPeriodOrderBySnapshotDateAscIdAsc(1L, "1 квартал 2026");
        verify(snapshotRepository, never()).findByClientIdOrderBySnapshotDateAscIdAsc(any());
    }

    @Test
    void getSnapshotsThrowsForUnknownClient() {
        when(clientRepository.existsById(42L)).thenReturn(false);

        assertThrows(DomainException.class, () -> clientService.getSnapshots(42L, null));
    }

    @Test
    void createSavesClientAndReturnsResponse() {
        when(clientRepository.existsByKcrCode("XYZ12345")).thenReturn(false);
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.create(
                new ClientCreateRequest(
                        "XYZ12345",
                        "123456789012",
                        null,
                        "New Organization",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                user(1L, "admin", Role.ADMIN));

        assertEquals("XYZ12345", response.kcrCode());
        assertEquals("New Organization", response.organizationName());

        ArgumentCaptor<Client> captor = ArgumentCaptor.forClass(Client.class);
        verify(clientRepository).save(captor.capture());
        assertEquals("XYZ12345", captor.getValue().getKcrCode());
        assertEquals("123456789012", captor.getValue().getInn());
        assertEquals("New Organization", captor.getValue().getOrganizationName());
    }

    @Test
    void createStoresClientTypesAndWorkStartDate() {
        when(clientRepository.existsByKcrCode("XYZ12345")).thenReturn(false);
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        clientService.create(
                new ClientCreateRequest(
                        "XYZ12345",
                        "123456789012",
                        null,
                        "New Organization",
                        null,
                        Set.of(ClientType.VIP, ClientType.TECH_PARTNER),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        LocalDate.of(2026, 1, 15)),
                user(1L, "admin", Role.ADMIN));

        ArgumentCaptor<Client> captor = ArgumentCaptor.forClass(Client.class);
        verify(clientRepository).save(captor.capture());
        assertEquals(
                Set.of(ClientType.VIP, ClientType.TECH_PARTNER),
                captor.getValue().getTypes());
        assertEquals(LocalDate.of(2026, 1, 15), captor.getValue().getWorkStartDate());
    }

    @Test
    void createForbidsOperatorSettingWorkStartDate() {
        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.create(
                        new ClientCreateRequest(
                                "XYZ12345",
                                "123456789012",
                                null,
                                "Organization",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                LocalDate.of(2026, 1, 15)),
                        user(7L, "operator", Role.OPERATOR)));
        assertEquals(ErrorCode.WORK_START_DATE_CHANGE_FORBIDDEN, exception.getErrorCode());
        verify(clientRepository, never()).save(any());
    }

    @Test
    void createRejectsDuplicateKcrCode() {
        when(clientRepository.existsByKcrCode("ABC12345")).thenReturn(true);

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.create(
                        new ClientCreateRequest(
                                "ABC12345",
                                "123456789012",
                                null,
                                "Organization",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null),
                        user(1L, "admin", Role.ADMIN)));
        assertEquals(ErrorCode.CLIENT_ALREADY_EXISTS, exception.getErrorCode());
        verify(clientRepository, never()).save(any());
    }

    @Test
    void updateAppliesOnlyProvidedFields() {
        Client client = client();
        client.setTariff("old-tariff");
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.update(
                1L,
                new ClientUpdateRequest(
                        null,
                        null,
                        "New Name",
                        null,
                        null,
                        null,
                        null,
                        "new-tariff",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                user(1L, "admin", Role.ADMIN));

        assertEquals("New Name", response.organizationName());
        assertEquals("new-tariff", response.tariff());
        assertEquals("ABC12345", response.kcrCode());
        assertEquals("123456789012", response.inn());
    }

    @Test
    void updateReplacesClientTypesOnlyWhenSetIsNotEmpty() {
        Client client = client();
        client.getTypes().add(ClientType.VIP);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        clientService.update(
                1L,
                new ClientUpdateRequest(
                        null,
                        null,
                        null,
                        null,
                        Set.of(ClientType.WORKS_VIA_MP),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                user(1L, "admin", Role.ADMIN));
        assertEquals(Set.of(ClientType.WORKS_VIA_MP), client.getTypes());

        clientService.update(
                1L,
                new ClientUpdateRequest(
                        null, null, null, null, Set.of(), null, null, null, null, null, null, null, null, null, null),
                user(1L, "admin", Role.ADMIN));
        assertEquals(Set.of(ClientType.WORKS_VIA_MP), client.getTypes());
    }

    @Test
    void updateAllowsAdminToChangeWorkStartDate() {
        Client client = client();
        client.setWorkStartDate(LocalDate.of(2026, 1, 15));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.update(
                1L,
                new ClientUpdateRequest(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        LocalDate.of(2026, 3, 1)),
                user(1L, "admin", Role.ADMIN));

        assertEquals(LocalDate.of(2026, 3, 1), response.workStartDate());
    }

    @Test
    void updateKeepsWorkStartDateWhenRequestHasNoDate() {
        Client client = client();
        client.setWorkStartDate(LocalDate.of(2026, 1, 15));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.update(
                1L,
                new ClientUpdateRequest(
                        null, null, "New Name", null, null, null, null, null, null, null, null, null, null, null, null),
                user(7L, "operator", Role.OPERATOR));

        assertEquals(LocalDate.of(2026, 1, 15), response.workStartDate());
    }

    @Test
    void updateForbidsOperatorChangingWorkStartDate() {
        Client client = client();
        client.setWorkStartDate(LocalDate.of(2026, 1, 15));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.update(
                        1L,
                        new ClientUpdateRequest(
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                LocalDate.of(2026, 3, 1)),
                        user(7L, "operator", Role.OPERATOR)));
        assertEquals(ErrorCode.WORK_START_DATE_CHANGE_FORBIDDEN, exception.getErrorCode());
    }

    @Test
    void updateForbidsOperatorSettingWorkStartDateWhenMissing() {
        Client client = client();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.update(
                        1L,
                        new ClientUpdateRequest(
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                LocalDate.of(2026, 3, 1)),
                        user(7L, "operator", Role.OPERATOR)));
        assertEquals(ErrorCode.WORK_START_DATE_CHANGE_FORBIDDEN, exception.getErrorCode());
    }

    @Test
    void getClientMarksClientAsNewcomerWithinSixMonthsOfBusinessToday() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-10T09:00:00Z"), ZoneId.of("UTC"));
        ClientService service = new ClientService(
                clientRepository,
                snapshotRepository,
                userRepository,
                eventService,
                new BusinessDateService(fixedClock, "Europe/Moscow"));
        Client recent = client();
        recent.setWorkStartDate(LocalDate.of(2026, 5, 11));
        Client boundary = client();
        boundary.setId(2L);
        boundary.setWorkStartDate(LocalDate.of(2026, 5, 10));
        Client withoutDate = client();
        withoutDate.setId(3L);
        withoutDate.setCreatedAt(LocalDate.of(2026, 9, 1).atStartOfDay().toInstant(ZoneOffset.UTC));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(recent));
        when(clientRepository.findById(2L)).thenReturn(Optional.of(boundary));
        when(clientRepository.findById(3L)).thenReturn(Optional.of(withoutDate));

        assertTrue(service.getClient(1L).isNewcomer());
        assertFalse(service.getClient(2L).isNewcomer());
        assertFalse(service.getClient(3L).isNewcomer());
    }

    @Test
    void updateRejectsBlankOrganizationName() {
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client()));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.update(
                        1L,
                        new ClientUpdateRequest(
                                null, null, "   ", null, null, null, null, null, null, null, null, null, null, null,
                                null),
                        user(1L, "admin", Role.ADMIN)));
        assertEquals(ErrorCode.BLANK_ORGANIZATION_NAME, exception.getErrorCode());
        verify(clientRepository, never()).save(any());
    }

    @Test
    void updateThrowsForUnknownClient() {
        when(clientRepository.findById(42L)).thenReturn(Optional.empty());

        assertThrows(
                DomainException.class,
                () -> clientService.update(
                        42L,
                        new ClientUpdateRequest(
                                null,
                                null,
                                "New Name",
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null,
                                null),
                        user(1L, "admin", Role.ADMIN)));
    }

    @Test
    void takeAssignsFreeInPoolClientSetsFirstCallStageAndRecordsEvents() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client free = client();
        free.setStage(WorkStage.IN_POOL);
        Client assigned = client();
        assigned.setAssignee(operator);
        assigned.setStage(WorkStage.FIRST_CALL);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(free), Optional.of(assigned));
        when(clientRepository.takeIfFree(1L, 7L, WorkStage.FIRST_CALL)).thenReturn(1);

        ClientResponse response = clientService.take(1L, operator);

        assertEquals(7L, response.assigneeId());
        assertEquals("operator", response.assigneeDisplayName());
        assertEquals(WorkStage.FIRST_CALL, response.stage());
        verify(eventService).record(assigned, operator, ClientEventType.ASSIGNEE_CHANGED, "Взят в работу: operator");
        verify(eventService).record(assigned, operator, ClientEventType.STAGE_CHANGED, "Этап: IN_POOL → FIRST_CALL");
    }

    @Test
    void takeSetsFirstCallStageForNotInWorkClientAndRecordsStageChanged() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client free = client();
        free.setStage(WorkStage.NOT_IN_WORK);
        Client assigned = client();
        assigned.setAssignee(operator);
        assigned.setStage(WorkStage.FIRST_CALL);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(free), Optional.of(assigned));
        when(clientRepository.takeIfFree(1L, 7L, WorkStage.FIRST_CALL)).thenReturn(1);

        ClientResponse response = clientService.take(1L, operator);

        assertEquals(WorkStage.FIRST_CALL, response.stage());
        verify(eventService).record(assigned, operator, ClientEventType.ASSIGNEE_CHANGED, "Взят в работу: operator");
        verify(eventService)
                .record(assigned, operator, ClientEventType.STAGE_CHANGED, "Этап: NOT_IN_WORK → FIRST_CALL");
    }

    @Test
    void takeKeepsWorkingStageAndSkipsStageChangedEvent() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client free = client();
        free.setStage(WorkStage.SECOND_CALL);
        Client taken = client();
        taken.setAssignee(operator);
        taken.setStage(WorkStage.SECOND_CALL);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(free), Optional.of(taken));
        when(clientRepository.takeIfFree(1L, 7L, WorkStage.SECOND_CALL)).thenReturn(1);

        ClientResponse response = clientService.take(1L, operator);

        assertEquals(7L, response.assigneeId());
        assertEquals(WorkStage.SECOND_CALL, response.stage());
        verify(eventService).record(taken, operator, ClientEventType.ASSIGNEE_CHANGED, "Взят в работу: operator");
        verify(eventService, never()).record(any(), any(), ArgumentMatchers.eq(ClientEventType.STAGE_CHANGED), any());
    }

    @Test
    void takeThrowsForClientTakenByAnotherOperator() {
        User operator = user(7L, "operator", Role.OPERATOR);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client()));
        when(clientRepository.takeIfFree(1L, 7L, WorkStage.FIRST_CALL)).thenReturn(0);

        DomainException exception = assertThrows(DomainException.class, () -> clientService.take(1L, operator));
        assertEquals(ErrorCode.CLIENT_ALREADY_TAKEN, exception.getErrorCode());
        verify(eventService, never()).record(any(), any(), any(), any());
    }

    @Test
    void takeThrowsForAlreadyAssignedClient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client taken = client();
        taken.setAssignee(user(8L, "other", Role.OPERATOR));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(taken));

        DomainException exception = assertThrows(DomainException.class, () -> clientService.take(1L, operator));
        assertEquals(ErrorCode.CLIENT_ALREADY_TAKEN, exception.getErrorCode());
        verify(clientRepository, never()).takeIfFree(any(), any(), any());
        verify(eventService, never()).record(any(), any(), any(), any());
    }

    @Test
    void takeThrowsForUnknownClient() {
        when(clientRepository.findById(42L)).thenReturn(Optional.empty());

        DomainException exception =
                assertThrows(DomainException.class, () -> clientService.take(42L, user(7L, "operator", Role.OPERATOR)));
        assertEquals(ErrorCode.CLIENT_NOT_FOUND, exception.getErrorCode());
        verify(clientRepository, never()).takeIfFree(any(), any(), any());
    }

    @Test
    void findDueTodayUsesBusinessZoneDateAroundMoscowMidnight() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-09T21:30:00Z"), ZoneId.of("UTC"));
        ClientService service = new ClientService(
                clientRepository,
                snapshotRepository,
                userRepository,
                eventService,
                new BusinessDateService(fixedClock, "Europe/Moscow"));
        Page<Client> clients = new PageImpl<>(List.of(client()), PageRequest.of(0, 20), 1);
        when(clientRepository.findAll(specificationCaptor.capture(), any(Pageable.class)))
                .thenReturn(clients);
        when(clientRepository.findAllByIdWithAssignee(List.of(1L))).thenReturn(List.of(client()));
        when(criteriaBuilder.lessThanOrEqualTo(
                        ArgumentMatchers.<Expression<LocalDate>>any(), businessDateCaptor.capture()))
                .thenReturn(predicate);

        service.findDueToday(user(1L, "admin", Role.ADMIN), PageRequest.of(0, 20));
        specificationCaptor.getValue().toPredicate(root, criteriaQuery, criteriaBuilder);

        assertEquals(LocalDate.of(2026, 11, 10), businessDateCaptor.getValue());
    }

    @Test
    void findDueTodayUsesBusinessZoneDateBeforeMoscowMidnight() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-11-09T20:30:00Z"), ZoneId.of("UTC"));
        ClientService service = new ClientService(
                clientRepository,
                snapshotRepository,
                userRepository,
                eventService,
                new BusinessDateService(fixedClock, "Europe/Moscow"));
        Page<Client> clients = new PageImpl<>(List.of(client()), PageRequest.of(0, 20), 1);
        when(clientRepository.findAll(specificationCaptor.capture(), any(Pageable.class)))
                .thenReturn(clients);
        when(clientRepository.findAllByIdWithAssignee(List.of(1L))).thenReturn(List.of(client()));
        when(criteriaBuilder.lessThanOrEqualTo(
                        ArgumentMatchers.<Expression<LocalDate>>any(), businessDateCaptor.capture()))
                .thenReturn(predicate);

        service.findDueToday(user(1L, "admin", Role.ADMIN), PageRequest.of(0, 20));
        specificationCaptor.getValue().toPredicate(root, criteriaQuery, criteriaBuilder);

        assertEquals(LocalDate.of(2026, 11, 9), businessDateCaptor.getValue());
    }

    @Test
    void updateAssignmentSetsAssigneeAndRecordsEvent() {
        User admin = user(1L, "admin", Role.ADMIN);
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(userRepository.findById(7L)).thenReturn(Optional.of(operator));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.updateAssignment(1L, new AssignmentUpdateRequest(7L), admin);

        assertEquals(7L, response.assigneeId());
        verify(eventService).record(client, admin, ClientEventType.ASSIGNEE_CHANGED, "Ответственный: — → operator");
    }

    @Test
    void updateAssignmentReleasesAssignee() {
        User admin = user(1L, "admin", Role.ADMIN);
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client();
        client.setAssignee(operator);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response = clientService.updateAssignment(1L, new AssignmentUpdateRequest(null), admin);

        assertNull(response.assigneeId());
        verify(eventService)
                .record(client, admin, ClientEventType.ASSIGNEE_CHANGED, "Ответственный: operator → освобождён");
    }

    @Test
    void updateAssignmentThrowsForUnknownUser() {
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client()));
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.updateAssignment(
                        1L, new AssignmentUpdateRequest(99L), user(1L, "admin", Role.ADMIN)));
        assertEquals(ErrorCode.USER_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void updateStageAllowsOperatorOnOwnClientForWorkStage() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client();
        client.setAssignee(operator);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(clientRepository.save(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClientResponse response =
                clientService.updateStage(1L, new StageUpdateRequest(WorkStage.FIRST_CALL, "дозвонились"), operator);

        assertEquals(WorkStage.FIRST_CALL, response.stage());
        verify(eventService)
                .record(client, operator, ClientEventType.STAGE_CHANGED, "Этап: NOT_IN_WORK → FIRST_CALL. дозвонились");
    }

    @Test
    void updateStageForbidsOperatorOnForeignClient() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client();
        client.setAssignee(user(8L, "other", Role.OPERATOR));
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.updateStage(1L, new StageUpdateRequest(WorkStage.FIRST_CALL, null), operator));
        assertEquals(ErrorCode.STAGE_CHANGE_FORBIDDEN, exception.getErrorCode());
        verify(clientRepository, never()).save(any());
    }

    @Test
    void updateStageForbidsOperatorPoolStages() {
        User operator = user(7L, "operator", Role.OPERATOR);
        Client client = client();
        client.setAssignee(operator);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.updateStage(1L, new StageUpdateRequest(WorkStage.IN_POOL, null), operator));
        assertEquals(ErrorCode.STAGE_CHANGE_FORBIDDEN, exception.getErrorCode());
    }

    @Test
    void updateStageAllowsAdminAnyStageAndSkipsNoOpChange() {
        User admin = user(1L, "admin", Role.ADMIN);
        Client client = client();
        client.setStage(WorkStage.FIRST_CALL);
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));

        ClientResponse response =
                clientService.updateStage(1L, new StageUpdateRequest(WorkStage.FIRST_CALL, null), admin);

        assertEquals(WorkStage.FIRST_CALL, response.stage());
        verify(eventService, never()).record(any(), any(), any(), any());
        verify(clientRepository, never()).save(any());
    }

    @Test
    void releaseByUserReleasesAllClientsInBulkAndRecordsEventPerClient() {
        User admin = user(1L, "admin", Role.ADMIN);
        Client first = client();
        Client second = client();
        second.setId(2L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "operator", Role.OPERATOR)));
        when(clientRepository.releaseAllFromUserReturningIds(7L)).thenReturn(List.of(1L, 2L));
        when(clientRepository.findAllById(List.of(1L, 2L))).thenReturn(List.of(first, second));

        ReleaseByUserResponse response = clientService.releaseByUser(new ReleaseByUserRequest(7L), admin);

        assertEquals(7L, response.userId());
        assertEquals(2, response.releasedCount());
        verify(eventService, times(2)).record(any(), any(), any(), any());
        verify(eventService)
                .record(first, admin, ClientEventType.ASSIGNEE_CHANGED, "Ответственный: operator → освобождён");
        verify(eventService)
                .record(second, admin, ClientEventType.ASSIGNEE_CHANGED, "Ответственный: operator → освобождён");
    }

    @Test
    void releaseByUserReturnsZeroReleasedForUserWithoutClients() {
        when(userRepository.findById(7L)).thenReturn(Optional.of(user(7L, "operator", Role.OPERATOR)));
        when(clientRepository.releaseAllFromUserReturningIds(7L)).thenReturn(List.of());

        ReleaseByUserResponse response =
                clientService.releaseByUser(new ReleaseByUserRequest(7L), user(1L, "admin", Role.ADMIN));

        assertEquals(0, response.releasedCount());
        verify(clientRepository, never()).findAllById(any());
        verify(eventService, never()).record(any(), any(), any(), any());
    }

    @Test
    void releaseByUserThrowsForUnknownUser() {
        when(userRepository.findById(99L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> clientService.releaseByUser(new ReleaseByUserRequest(99L), user(1L, "admin", Role.ADMIN)));
        assertEquals(ErrorCode.USER_NOT_FOUND, exception.getErrorCode());
        verify(clientRepository, never()).releaseAllFromUserReturningIds(any());
    }
}

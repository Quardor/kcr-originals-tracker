package ru.quard0r.kcrbackend.clients.events;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimCreateRequest;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimListResponse;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimResponse;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimUpdateRequest;
import ru.quard0r.kcrbackend.clients.events.dto.SanctionCreateRequest;
import ru.quard0r.kcrbackend.clients.events.dto.SanctionResponse;
import ru.quard0r.kcrbackend.clients.events.dto.SanctionUpdateRequest;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class ClaimServiceTest {

    @Mock
    private ClaimRepository claimRepository;

    @Mock
    private SanctionRepository sanctionRepository;

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private ClientEventService eventService;

    @InjectMocks
    private ClaimService claimService;

    private final User admin = User.builder()
            .id(1L)
            .username("admin")
            .password("password123")
            .role(Role.ADMIN)
            .build();

    private Client client() {
        return Client.builder()
                .id(1L)
                .kcrCode("ABC12345")
                .inn("123456789012")
                .organizationName("Organization")
                .build();
    }

    private Claim claim() {
        return Claim.builder()
                .id(5L)
                .client(client())
                .number("ПР-1")
                .claimDate(LocalDate.of(2026, 11, 1))
                .status(ClaimStatus.NEW)
                .build();
    }

    @Test
    void findClaimsFiltersByStatusAndMapsClientFields() {
        Claim claim = claim();
        PageRequest pageRequest = PageRequest.of(0, 200, Sort.by(Sort.Order.desc("claimDate"), Sort.Order.desc("id")));
        when(claimRepository.findByStatusIn(List.of(ClaimStatus.NEW), pageRequest))
                .thenReturn(new PageImpl<>(List.of(claim), pageRequest, 1));
        when(clientRepository.findAllById(List.of(1L))).thenReturn(List.of(client()));

        ClaimListResponse response = claimService.findClaims("NEW", 200);

        assertEquals(1, response.total());
        assertEquals(1, response.items().size());
        assertEquals(5L, response.items().get(0).claimId());
        assertEquals(1L, response.items().get(0).clientId());
        assertEquals("ABC12345", response.items().get(0).kcrCode());
        assertEquals("Organization", response.items().get(0).clientName());
        assertEquals("ПР-1", response.items().get(0).number());
        assertEquals(ClaimStatus.NEW, response.items().get(0).status());
    }

    @Test
    void findClaimsWithoutStatusLoadsAllClaims() {
        Claim claim = claim();
        PageRequest pageRequest = PageRequest.of(0, 50, Sort.by(Sort.Order.desc("claimDate"), Sort.Order.desc("id")));
        when(claimRepository.findAll(pageRequest)).thenReturn(new PageImpl<>(List.of(claim), pageRequest, 1));
        when(clientRepository.findAllById(List.of(1L))).thenReturn(List.of(client()));

        ClaimListResponse response = claimService.findClaims(null, 50);

        assertEquals(1, response.total());
        assertEquals(1, response.items().size());
    }

    @Test
    void findClaimsRejectsUnknownStatusWithBadRequest() {
        DomainException exception =
                assertThrows(DomainException.class, () -> claimService.findClaims("WRONG,NEW", 200));

        assertEquals(ErrorCode.INVALID_REQUEST_PARAMETER, exception.getErrorCode());
    }

    @Test
    void createRegistersClaimWithDefaultStatusAndEvent() {
        Client client = client();
        when(clientRepository.findById(1L)).thenReturn(Optional.of(client));
        when(claimRepository.save(any(Claim.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ClaimResponse response = claimService.create(
                1L, new ClaimCreateRequest("ПР-1", LocalDate.of(2026, 11, 1), "INC-7", null, null, "долг"), admin);

        assertEquals(ClaimStatus.NEW, response.status());
        assertEquals("ПР-1", response.number());
        verify(eventService)
                .record(client, admin, ClientEventType.CLAIM, "Претензия №ПР-1 зарегистрирована (статус NEW)");
    }

    @Test
    void updateRecordsStatusAndReceivedChanges() {
        Claim claim = claim();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));

        claimService.update(5L, new ClaimUpdateRequest(null, LocalDate.of(2026, 11, 5), ClaimStatus.SENT, null), admin);

        assertEquals(ClaimStatus.SENT, claim.getStatus());
        assertEquals(LocalDate.of(2026, 11, 5), claim.getReceivedByClientAt());
        verify(eventService)
                .record(
                        claim.getClient(),
                        admin,
                        ClientEventType.CLAIM,
                        "Претензия №ПР-1: статус NEW → SENT, получена клиентом 2026-11-05");
    }

    @Test
    void updateCommentRecordsEvent() {
        Claim claim = claim();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));

        claimService.update(5L, new ClaimUpdateRequest(null, null, null, "комментарий"), admin);

        assertEquals("комментарий", claim.getComment());
        verify(eventService)
                .record(claim.getClient(), admin, ClientEventType.CLAIM, "Претензия №ПР-1: комментарий изменён");
    }

    @Test
    void updateWithoutChangesRecordsNoEvent() {
        Claim claim = claim();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));

        claimService.update(5L, new ClaimUpdateRequest(null, null, null, null), admin);

        verify(eventService, never()).record(any(), any(), any(), any());
    }

    @Test
    void updateRejectsStatusTransitionOutsideChain() {
        Claim claim = claim();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> claimService.update(5L, new ClaimUpdateRequest(null, null, ClaimStatus.RECEIVED, null), admin));

        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
        assertEquals(ClaimStatus.NEW, claim.getStatus());
        verify(eventService, never()).record(any(), any(), any(), any());
    }

    @Test
    void updateRejectsTerminalStatusTransition() {
        Claim claim = Claim.builder()
                .id(5L)
                .client(client())
                .number("ПР-1")
                .claimDate(LocalDate.of(2026, 11, 1))
                .status(ClaimStatus.CANCELLED)
                .build();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> claimService.update(5L, new ClaimUpdateRequest(null, null, ClaimStatus.NEW, null), admin));

        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
        assertEquals(ClaimStatus.CANCELLED, claim.getStatus());
    }

    @Test
    void updateThrowsForUnknownClaim() {
        when(claimRepository.findById(42L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> claimService.update(42L, new ClaimUpdateRequest(null, null, ClaimStatus.SENT, null), admin));
        assertEquals(ErrorCode.CLAIM_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void addSanctionDefaultsToPlannedAndRecordsEvent() {
        Claim claim = claim();
        when(claimRepository.findById(5L)).thenReturn(Optional.of(claim));
        when(sanctionRepository.save(any(Sanction.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(sanctionRepository.findByClaimIdInOrderByIdAsc(List.of(5L)))
                .thenReturn(List.of(Sanction.builder()
                        .id(9L)
                        .claim(claim)
                        .name("приостановка")
                        .status(SanctionStatus.PLANNED)
                        .build()));

        ClaimResponse response = claimService.addSanction(5L, new SanctionCreateRequest("приостановка", null), admin);

        assertEquals(1, response.sanctions().size());
        assertEquals(SanctionStatus.PLANNED, response.sanctions().get(0).status());
        verify(eventService)
                .record(
                        claim.getClient(),
                        admin,
                        ClientEventType.SANCTION,
                        "Санкция «приостановка» по претензии №ПР-1: PLANNED");
    }

    @Test
    void updateSanctionRecordsStatusChange() {
        Sanction sanction = Sanction.builder()
                .id(9L)
                .claim(claim())
                .name("приостановка")
                .status(SanctionStatus.PLANNED)
                .build();
        when(sanctionRepository.findById(9L)).thenReturn(Optional.of(sanction));
        when(sanctionRepository.findByClaimIdInOrderByIdAsc(List.of(5L))).thenReturn(List.of(sanction));

        claimService.updateSanction(9L, new SanctionUpdateRequest(null, SanctionStatus.APPLIED), admin);

        assertEquals(SanctionStatus.APPLIED, sanction.getStatus());
        verify(eventService)
                .record(
                        sanction.getClaim().getClient(),
                        admin,
                        ClientEventType.SANCTION,
                        "Санкция «приостановка» по претензии №ПР-1: статус PLANNED → APPLIED");
    }

    @Test
    void updateSanctionRecordsRenameWithOldAndNewName() {
        Sanction sanction = Sanction.builder()
                .id(9L)
                .claim(claim())
                .name("приостановка")
                .status(SanctionStatus.PLANNED)
                .build();
        when(sanctionRepository.findById(9L)).thenReturn(Optional.of(sanction));
        when(sanctionRepository.findByClaimIdInOrderByIdAsc(List.of(5L))).thenReturn(List.of(sanction));

        claimService.updateSanction(9L, new SanctionUpdateRequest("приостановка счёта", null), admin);

        assertEquals("приостановка счёта", sanction.getName());
        verify(eventService)
                .record(
                        sanction.getClaim().getClient(),
                        admin,
                        ClientEventType.SANCTION,
                        "Санкция «приостановка счёта» по претензии №ПР-1: название «приостановка» → «приостановка счёта»");
    }

    @Test
    void updateSanctionRejectsStatusTransitionOutsideChain() {
        Sanction sanction = Sanction.builder()
                .id(9L)
                .claim(claim())
                .name("приостановка")
                .status(SanctionStatus.APPLIED)
                .build();
        when(sanctionRepository.findById(9L)).thenReturn(Optional.of(sanction));

        DomainException exception = assertThrows(
                DomainException.class,
                () -> claimService.updateSanction(9L, new SanctionUpdateRequest(null, SanctionStatus.PLANNED), admin));

        assertEquals(ErrorCode.VALIDATION_FAILED, exception.getErrorCode());
        assertEquals(SanctionStatus.APPLIED, sanction.getStatus());
    }

    @Test
    void updateSanctionThrowsForUnknownSanction() {
        when(sanctionRepository.findById(42L)).thenReturn(Optional.empty());

        DomainException exception = assertThrows(
                DomainException.class,
                () -> claimService.updateSanction(42L, new SanctionUpdateRequest(null, SanctionStatus.APPLIED), admin));
        assertEquals(ErrorCode.SANCTION_NOT_FOUND, exception.getErrorCode());
    }

    @Test
    void getByClientGroupsSanctionsUnderClaims() {
        Claim first = claim();
        Claim second = Claim.builder()
                .id(6L)
                .client(client())
                .number("ПР-2")
                .claimDate(LocalDate.of(2026, 11, 2))
                .status(ClaimStatus.SENT)
                .build();
        when(clientRepository.existsById(1L)).thenReturn(true);
        when(claimRepository.findByClientIdOrderByIdAsc(1L)).thenReturn(List.of(first, second));
        when(sanctionRepository.findByClaimIdInOrderByIdAsc(List.of(5L, 6L)))
                .thenReturn(List.of(
                        Sanction.builder()
                                .id(9L)
                                .claim(first)
                                .name("s1")
                                .status(SanctionStatus.APPLIED)
                                .build(),
                        Sanction.builder()
                                .id(10L)
                                .claim(second)
                                .name("s2")
                                .status(SanctionStatus.PLANNED)
                                .build()));

        List<ClaimResponse> response = claimService.getByClient(1L);

        assertEquals(2, response.size());
        assertEquals(
                List.of("s1"),
                response.get(0).sanctions().stream().map(SanctionResponse::name).toList());
        assertEquals(
                List.of("s2"),
                response.get(1).sanctions().stream().map(SanctionResponse::name).toList());
    }
}

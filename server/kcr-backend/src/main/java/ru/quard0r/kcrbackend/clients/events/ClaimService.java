package ru.quard0r.kcrbackend.clients.events;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimCreateRequest;
import ru.quard0r.kcrbackend.clients.events.dto.ClaimListItemResponse;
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
import ru.quard0r.kcrbackend.users.model.User;

@Service
@RequiredArgsConstructor
public class ClaimService {

    private final ClaimRepository claimRepository;
    private final SanctionRepository sanctionRepository;
    private final ClientRepository clientRepository;
    private final ClientEventService eventService;

    @Transactional(readOnly = true)
    public ClaimListResponse findClaims(String status, int limit) {
        Collection<ClaimStatus> statuses = parseStatuses(status);
        PageRequest pageRequest =
                PageRequest.of(0, limit, Sort.by(Sort.Order.desc("claimDate"), Sort.Order.desc("id")));
        Page<Claim> page = statuses.isEmpty()
                ? claimRepository.findAll(pageRequest)
                : claimRepository.findByStatusIn(statuses, pageRequest);
        Map<Long, Client> clientsById = clientRepository
                .findAllById(page.getContent().stream()
                        .map(claim -> claim.getClient().getId())
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(Client::getId, Function.identity()));
        List<ClaimListItemResponse> items = page.getContent().stream()
                .map(claim -> ClaimListItemResponse.from(
                        claim, clientsById.get(claim.getClient().getId())))
                .toList();
        return ClaimListResponse.builder()
                .total(page.getTotalElements())
                .items(items)
                .build();
    }

    private static Collection<ClaimStatus> parseStatuses(String status) {
        if (status == null || status.isBlank()) {
            return List.of();
        }
        try {
            return Arrays.stream(status.split(","))
                    .map(String::trim)
                    .filter(part -> !part.isEmpty())
                    .map(ClaimStatus::valueOf)
                    .toList();
        } catch (IllegalArgumentException e) {
            throw new DomainException(ErrorCode.INVALID_REQUEST_PARAMETER);
        }
    }

    @Transactional(readOnly = true)
    public List<ClaimResponse> getByClient(Long clientId) {
        if (!clientRepository.existsById(clientId)) {
            throw new DomainException(ErrorCode.CLIENT_NOT_FOUND);
        }
        List<Claim> claims = claimRepository.findByClientIdOrderByIdAsc(clientId);
        Map<Long, List<Sanction>> sanctionsByClaim = loadSanctions(claims);
        return claims.stream()
                .map(claim -> ClaimResponse.from(
                        claim,
                        sanctionsByClaim.getOrDefault(claim.getId(), List.of()).stream()
                                .map(SanctionResponse::from)
                                .toList()))
                .toList();
    }

    @Transactional
    public ClaimResponse create(Long clientId, ClaimCreateRequest request, User admin) {
        Client client =
                clientRepository.findById(clientId).orElseThrow(() -> new DomainException(ErrorCode.CLIENT_NOT_FOUND));
        Claim claim = claimRepository.save(Claim.builder()
                .client(client)
                .number(request.number())
                .claimDate(request.claimDate())
                .incidentNumber(request.incidentNumber())
                .receivedByClientAt(request.receivedByClientAt())
                .status(request.status() == null ? ClaimStatus.NEW : request.status())
                .comment(request.comment())
                .build());
        eventService.record(
                client,
                admin,
                ClientEventType.CLAIM,
                "Претензия №%s зарегистрирована (статус %s)".formatted(claim.getNumber(), claim.getStatus()));
        return toResponse(claim, List.of());
    }

    @Transactional
    public ClaimResponse update(Long claimId, ClaimUpdateRequest request, User admin) {
        Claim claim = getClaim(claimId);
        List<String> changes = new ArrayList<>();
        if (request.status() != null && request.status() != claim.getStatus()) {
            assertClaimTransitionAllowed(claim.getStatus(), request.status());
            changes.add("статус %s → %s".formatted(claim.getStatus(), request.status()));
            claim.setStatus(request.status());
        }
        if (request.receivedByClientAt() != null
                && !request.receivedByClientAt().equals(claim.getReceivedByClientAt())) {
            changes.add("получена клиентом %s".formatted(request.receivedByClientAt()));
            claim.setReceivedByClientAt(request.receivedByClientAt());
        }
        if (request.incidentNumber() != null && !request.incidentNumber().equals(claim.getIncidentNumber())) {
            changes.add("инцидент №%s".formatted(request.incidentNumber()));
            claim.setIncidentNumber(request.incidentNumber());
        }
        if (request.comment() != null && !request.comment().equals(claim.getComment())) {
            changes.add("комментарий изменён");
            claim.setComment(request.comment());
        }
        if (!changes.isEmpty()) {
            eventService.record(
                    claim.getClient(),
                    admin,
                    ClientEventType.CLAIM,
                    "Претензия №%s: %s".formatted(claim.getNumber(), String.join(", ", changes)));
        }
        return toResponse(claim, sanctionsOf(claim));
    }

    @Transactional
    public ClaimResponse addSanction(Long claimId, SanctionCreateRequest request, User admin) {
        Claim claim = getClaim(claimId);
        Sanction sanction = sanctionRepository.save(Sanction.builder()
                .claim(claim)
                .name(request.name())
                .status(request.status() == null ? SanctionStatus.PLANNED : request.status())
                .build());
        eventService.record(
                claim.getClient(),
                admin,
                ClientEventType.SANCTION,
                "Санкция «%s» по претензии №%s: %s"
                        .formatted(sanction.getName(), claim.getNumber(), sanction.getStatus()));
        return toResponse(claim, sanctionsOf(claim));
    }

    @Transactional
    public ClaimResponse updateSanction(Long sanctionId, SanctionUpdateRequest request, User admin) {
        Sanction sanction = sanctionRepository
                .findById(sanctionId)
                .orElseThrow(() -> new DomainException(ErrorCode.SANCTION_NOT_FOUND));
        List<String> changes = new ArrayList<>();
        if (request.status() != null && request.status() != sanction.getStatus()) {
            assertSanctionTransitionAllowed(sanction.getStatus(), request.status());
            changes.add("статус %s → %s".formatted(sanction.getStatus(), request.status()));
            sanction.setStatus(request.status());
        }
        if (request.name() != null && !request.name().equals(sanction.getName())) {
            changes.add("название «%s» → «%s»".formatted(sanction.getName(), request.name()));
            sanction.setName(request.name());
        }
        Claim claim = sanction.getClaim();
        if (!changes.isEmpty()) {
            eventService.record(
                    claim.getClient(),
                    admin,
                    ClientEventType.SANCTION,
                    "Санкция «%s» по претензии №%s: %s"
                            .formatted(sanction.getName(), claim.getNumber(), String.join(", ", changes)));
        }
        return toResponse(claim, sanctionsOf(claim));
    }

    private void assertClaimTransitionAllowed(ClaimStatus current, ClaimStatus target) {
        boolean allowed = switch (current) {
            case NEW -> target == ClaimStatus.SENT;
            case SENT -> target == ClaimStatus.RECEIVED;
            case RECEIVED -> target == ClaimStatus.SATISFIED || target == ClaimStatus.CANCELLED;
            case SATISFIED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED);
        }
    }

    private void assertSanctionTransitionAllowed(SanctionStatus current, SanctionStatus target) {
        boolean allowed = switch (current) {
            case PLANNED -> target == SanctionStatus.APPLIED || target == SanctionStatus.CANCELLED;
            case APPLIED, CANCELLED -> false;
        };
        if (!allowed) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED);
        }
    }

    private Map<Long, List<Sanction>> loadSanctions(List<Claim> claims) {
        if (claims.isEmpty()) {
            return Map.of();
        }
        return sanctionRepository
                .findByClaimIdInOrderByIdAsc(claims.stream().map(Claim::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(sanction -> sanction.getClaim().getId()));
    }

    private List<SanctionResponse> sanctionsOf(Claim claim) {
        return sanctionRepository.findByClaimIdInOrderByIdAsc(List.of(claim.getId())).stream()
                .map(SanctionResponse::from)
                .toList();
    }

    private ClaimResponse toResponse(Claim claim, List<SanctionResponse> sanctions) {
        return ClaimResponse.from(claim, sanctions);
    }

    private Claim getClaim(Long claimId) {
        return claimRepository.findById(claimId).orElseThrow(() -> new DomainException(ErrorCode.CLAIM_NOT_FOUND));
    }
}

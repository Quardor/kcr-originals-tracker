package ru.quard0r.kcrbackend.clients.events;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.StagePolicy;
import ru.quard0r.kcrbackend.clients.events.dto.EventCreateRequest;
import ru.quard0r.kcrbackend.clients.events.dto.EventResponse;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.PageResponse;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@Service
@RequiredArgsConstructor
public class ClientEventService {

    private final ClientEventRepository eventRepository;
    private final ClientRepository clientRepository;

    @Transactional(readOnly = true)
    public PageResponse<EventResponse> getEvents(Long clientId, ClientEventType type, Pageable pageable) {
        requireClient(clientId);
        Page<ClientEvent> page = type == null
                ? eventRepository.findByClientIdWithAuthor(clientId, pageable)
                : eventRepository.findByClientIdAndTypeWithAuthor(clientId, type, pageable);
        return PageResponse.from(page.map(EventResponse::from));
    }

    @Transactional
    public EventResponse create(Long clientId, EventCreateRequest request, User author) {
        Client client = getClient(clientId);
        assertAuthorMayCreateEvent(client, author);
        if (!request.type().isManuallyCreatable()) {
            throw new DomainException(ErrorCode.EVENT_TYPE_NOT_ALLOWED);
        }
        if (request.type() != ClientEventType.CALL) {
            requireCallOnlyFieldsAbsent(request);
        }
        if (request.type() == ClientEventType.CALL && request.callResult() == null) {
            throw new DomainException(ErrorCode.CALL_RESULT_REQUIRED);
        }

        if (request.type() == ClientEventType.CALL && request.nextContactAt() != null) {
            client.setNextContactAt(request.nextContactAt());
        }
        if (request.stage() != null) {
            if (request.type() != ClientEventType.CALL) {
                throw new DomainException(ErrorCode.EVENT_FIELD_NOT_ALLOWED);
            }
            applyStageFromCall(client, request.stage(), author);
        }

        ClientEvent event = eventRepository.save(ClientEvent.builder()
                .client(client)
                .author(author)
                .type(request.type())
                .comment(request.comment())
                .callResult(request.callResult())
                .agreement(request.agreement())
                .clientDeadline(request.clientDeadline())
                .nextContactAt(request.nextContactAt())
                .recordUrl(request.recordUrl())
                .build());
        return EventResponse.from(event);
    }

    @Transactional
    public void record(Client client, User author, ClientEventType type, String comment) {
        eventRepository.save(ClientEvent.builder()
                .client(client)
                .author(author)
                .type(type)
                .comment(comment)
                .build());
    }

    private void assertAuthorMayCreateEvent(Client client, User author) {
        if (author.getRole() == Role.ADMIN) {
            return;
        }
        if (client.getAssignee() == null
                || author.getId() != client.getAssignee().getId()) {
            throw new AccessDeniedException("Client events are allowed only for the assigned operator");
        }
    }

    private void applyStageFromCall(Client client, WorkStage target, User author) {
        if (client.getStage() == target) {
            return;
        }
        StagePolicy.assertChangeAllowed(author, client, target);
        WorkStage previous = client.getStage();
        client.setStage(target);
        record(client, author, ClientEventType.STAGE_CHANGED, "Этап: %s → %s".formatted(previous, target));
    }

    private void requireCallOnlyFieldsAbsent(EventCreateRequest request) {
        if (request.callResult() != null
                || request.agreement() != null
                || request.clientDeadline() != null
                || request.nextContactAt() != null
                || request.recordUrl() != null) {
            throw new DomainException(ErrorCode.EVENT_FIELD_NOT_ALLOWED);
        }
    }

    private Client getClient(Long clientId) {
        return clientRepository.findById(clientId).orElseThrow(() -> new DomainException(ErrorCode.CLIENT_NOT_FOUND));
    }

    private void requireClient(Long clientId) {
        if (!clientRepository.existsById(clientId)) {
            throw new DomainException(ErrorCode.CLIENT_NOT_FOUND);
        }
    }
}

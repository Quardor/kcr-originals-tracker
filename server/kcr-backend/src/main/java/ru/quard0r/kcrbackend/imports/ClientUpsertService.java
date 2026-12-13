package ru.quard0r.kcrbackend.imports;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.common.error.DomainException;
import ru.quard0r.kcrbackend.common.error.ErrorCode;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.parser.ClientExcelParser;
import ru.quard0r.kcrbackend.imports.parser.ParseResult;
import ru.quard0r.kcrbackend.users.model.User;

@Slf4j
@Service
@RequiredArgsConstructor
public class ClientUpsertService {

    private final ClientRepository clientRepository;
    private final ClientEventRepository eventRepository;
    private final ClientExcelParser parser = new ClientExcelParser();

    public ParseResult<ClientUpsertCommand> parse(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new DomainException(ErrorCode.IMPORT_FILE_REQUIRED);
        }
        try {
            return parser.parse(file.getInputStream());
        } catch (IOException | RuntimeException e) {
            log.warn("Client import file rejected: {}", e.toString());
            log.debug("Client import file parsing failure", e);
            throw new DomainException(ErrorCode.IMPORT_FILE_UNREADABLE);
        }
    }

    @Transactional(readOnly = true)
    public ClientImportPlan plan(List<ClientUpsertCommand> commands) {
        Map<String, Client> existing = loadExisting(commands);
        List<ClientRowPlan> rows = new ArrayList<>(commands.size());
        for (ClientUpsertCommand command : commands) {
            Client client = existing.get(command.kcrCode());
            if (client != null) {
                rows.add(new ClientRowPlan(command, ImportRowAction.UPDATE, client, null));
            } else if (hasRequiredCard(command)) {
                rows.add(new ClientRowPlan(command, ImportRowAction.CREATE, null, null));
            } else {
                rows.add(new ClientRowPlan(command, ImportRowAction.SKIPPED, null, missingCardMessage(command)));
            }
        }
        return new ClientImportPlan(rows);
    }

    @Transactional
    public void apply(ClientImportPlan plan, long sessionId, User author) {
        List<Client> toCreate = new ArrayList<>();
        List<Client> toUpdate = new ArrayList<>();
        List<String> updateComments = new ArrayList<>();
        for (ClientRowPlan row : plan.rows()) {
            if (row.action() == ImportRowAction.CREATE) {
                toCreate.add(toNewClient(row.command()));
            } else if (row.action() == ImportRowAction.UPDATE) {
                List<String> changedLabels = patchAndCollectChangedLabels(row.target(), row.command());
                if (!changedLabels.isEmpty()) {
                    toUpdate.add(row.target());
                    updateComments.add("Импорт клиентов (загрузка №%d): обновлён (изменены: %s)"
                            .formatted(sessionId, String.join(", ", changedLabels)));
                }
            }
        }

        List<Client> savedNew = clientRepository.saveAll(toCreate);
        clientRepository.saveAll(toUpdate);

        List<ClientEvent> events = new ArrayList<>(savedNew.size() + toUpdate.size());
        for (Client c : savedNew) {
            events.add(buildEvent(
                    c, author, ClientEventType.IMPORT, "Импорт клиентов (загрузка №%d): создан".formatted(sessionId)));
        }
        for (int i = 0; i < toUpdate.size(); i++) {
            events.add(buildEvent(toUpdate.get(i), author, ClientEventType.IMPORT, updateComments.get(i)));
        }
        if (!events.isEmpty()) {
            eventRepository.saveAll(events);
        }
    }

    private Map<String, Client> loadExisting(List<ClientUpsertCommand> commands) {
        if (commands.isEmpty()) {
            return Map.of();
        }
        return clientRepository
                .findByKcrCodeIn(
                        commands.stream().map(ClientUpsertCommand::kcrCode).toList())
                .stream()
                .collect(Collectors.toMap(Client::getKcrCode, Function.identity()));
    }

    private boolean hasRequiredCard(ClientUpsertCommand command) {
        return !isBlank(command.inn()) && !isBlank(command.organizationName());
    }

    private String missingCardMessage(ClientUpsertCommand command) {
        List<String> missing = new ArrayList<>();
        if (isBlank(command.inn())) {
            missing.add("INN");
        }
        if (isBlank(command.organizationName())) {
            missing.add("organization name");
        }
        return "New client %s cannot be created: missing %s".formatted(command.kcrCode(), String.join(", ", missing));
    }

    private Client toNewClient(ClientUpsertCommand command) {
        return Client.builder()
                .kcrCode(command.kcrCode())
                .inn(command.inn())
                .kpp(command.kpp())
                .organizationName(command.organizationName())
                .internalId(command.internalId())
                .types(new HashSet<>(command.clientTypes()))
                .kcrActive(command.kcrActive())
                .kcrBlocked(command.kcrBlocked())
                .tariff(command.tariff())
                .ekbTravelTime(command.ekbTravelTime())
                .manager(command.manager())
                .flags(command.flags())
                .contactPerson(command.contactPerson())
                .contactPhone(command.contactPhone())
                .contactEmail(command.contactEmail())
                .workStartDate(command.workStartDate())
                .build();
    }

    private List<String> patchAndCollectChangedLabels(Client client, ClientUpsertCommand command) {
        ClientState before = ClientState.of(client);
        patch(client, command);
        return before.changedLabels(client, command.clientTypes());
    }

    private void patch(Client client, ClientUpsertCommand command) {
        if (command.inn() != null) {
            client.setInn(command.inn());
        }
        if (command.kpp() != null) {
            client.setKpp(command.kpp());
        }
        if (command.organizationName() != null) {
            client.setOrganizationName(command.organizationName());
        }
        if (command.internalId() != null) {
            client.setInternalId(command.internalId());
        }
        if (!command.clientTypes().isEmpty()) {
            client.getTypes().clear();
            client.getTypes().addAll(command.clientTypes());
        }
        if (command.kcrActive() != null) {
            client.setKcrActive(command.kcrActive());
        }
        if (command.kcrBlocked() != null) {
            client.setKcrBlocked(command.kcrBlocked());
        }
        if (command.tariff() != null) {
            client.setTariff(command.tariff());
        }
        if (command.ekbTravelTime() != null) {
            client.setEkbTravelTime(command.ekbTravelTime());
        }
        if (command.manager() != null) {
            client.setManager(command.manager());
        }
        if (command.flags() != null) {
            client.setFlags(command.flags());
        }
        if (command.contactPerson() != null) {
            client.setContactPerson(command.contactPerson());
        }
        if (command.contactPhone() != null) {
            client.setContactPhone(command.contactPhone());
        }
        if (command.contactEmail() != null) {
            client.setContactEmail(command.contactEmail());
        }
        if (command.workStartDate() != null) {
            client.setWorkStartDate(command.workStartDate());
        }
    }

    private ClientEvent buildEvent(Client client, User author, ClientEventType type, String comment) {
        return ClientEvent.builder()
                .client(client)
                .author(author)
                .type(type)
                .comment(comment)
                .build();
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    record ClientImportPlan(List<ClientRowPlan> rows) {}

    record ClientRowPlan(ClientUpsertCommand command, ImportRowAction action, Client target, String message) {}

    private record ClientState(
            String inn,
            String kpp,
            String organizationName,
            String internalId,
            Set<ClientType> types,
            Boolean kcrActive,
            Boolean kcrBlocked,
            String tariff,
            String ekbTravelTime,
            String manager,
            List<String> flags,
            String contactPerson,
            String contactPhone,
            String contactEmail,
            LocalDate workStartDate) {

        static ClientState of(Client client) {
            return new ClientState(
                    client.getInn(),
                    client.getKpp(),
                    client.getOrganizationName(),
                    client.getInternalId(),
                    Set.copyOf(client.getTypes()),
                    client.getKcrActive(),
                    client.getKcrBlocked(),
                    client.getTariff(),
                    client.getEkbTravelTime(),
                    client.getManager(),
                    client.getFlags() == null ? null : List.copyOf(client.getFlags()),
                    client.getContactPerson(),
                    client.getContactPhone(),
                    client.getContactEmail(),
                    client.getWorkStartDate());
        }

        List<String> changedLabels(Client updated, Set<ClientType> incomingTypes) {
            List<String> labels = new ArrayList<>();
            if (!Objects.equals(inn, updated.getInn())) {
                labels.add("ИНН");
            }
            if (!Objects.equals(kpp, updated.getKpp())) {
                labels.add("КПП");
            }
            if (!Objects.equals(organizationName, updated.getOrganizationName())) {
                labels.add("наименование");
            }
            if (!Objects.equals(internalId, updated.getInternalId())) {
                labels.add("внутренний id");
            }
            if (!incomingTypes.isEmpty() && !types.equals(incomingTypes)) {
                labels.add("тип клиента");
            }
            if (!Objects.equals(kcrActive, updated.getKcrActive())) {
                labels.add("действует ли КЦР");
            }
            if (!Objects.equals(kcrBlocked, updated.getKcrBlocked())) {
                labels.add("блокировка в сервисе");
            }
            if (!Objects.equals(tariff, updated.getTariff())) {
                labels.add("тариф");
            }
            if (!Objects.equals(ekbTravelTime, updated.getEkbTravelTime())) {
                labels.add("время от Екатеринбурга");
            }
            if (!Objects.equals(manager, updated.getManager())) {
                labels.add("ФИО менеджера");
            }
            if (!Objects.equals(flags, updated.getFlags())) {
                labels.add("спец. признаки");
            }
            if (!Objects.equals(contactPerson, updated.getContactPerson())) {
                labels.add("контактное лицо");
            }
            if (!Objects.equals(contactPhone, updated.getContactPhone())) {
                labels.add("контактный телефон");
            }
            if (!Objects.equals(contactEmail, updated.getContactEmail())) {
                labels.add("контактный email");
            }
            if (!Objects.equals(workStartDate, updated.getWorkStartDate())) {
                labels.add("дата начала работы");
            }
            return labels;
        }
    }
}

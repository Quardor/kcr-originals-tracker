package ru.quard0r.kcrbackend.imports;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.quard0r.kcrbackend.clients.events.ClientEvent;
import ru.quard0r.kcrbackend.clients.events.ClientEventRepository;
import ru.quard0r.kcrbackend.clients.events.ClientEventType;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.imports.dto.ClientUpsertCommand;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.users.model.Role;
import ru.quard0r.kcrbackend.users.model.User;

@ExtendWith(MockitoExtension.class)
class ClientUpsertServiceTest {

    @Mock
    private ClientRepository clientRepository;

    @Mock
    private ClientEventRepository eventRepository;

    @InjectMocks
    private ClientUpsertService clientUpsertService;

    @Captor
    private ArgumentCaptor<List<Client>> clientsCaptor;

    @Captor
    private ArgumentCaptor<List<ClientEvent>> eventsCaptor;

    private User author;

    @BeforeEach
    void setUp() {
        author = User.builder()
                .id(1L)
                .username("admin")
                .displayName("admin")
                .role(Role.ADMIN)
                .build();
    }

    @Test
    void applyCreatesClientWithTypesAndWorkStartDate() {
        ClientUpsertCommand command = command("AAA11111")
                .clientTypes(Set.of(ClientType.VIP, ClientType.NEWCOMER))
                .workStartDate(LocalDate.of(2026, 1, 15))
                .build();
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of());
        when(clientRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        clientUpsertService.apply(clientUpsertService.plan(List.of(command)), 5L, author);

        verify(clientRepository, times(2)).saveAll(clientsCaptor.capture());
        Client created = clientsCaptor.getAllValues().get(0).get(0);
        assertEquals(Set.of(ClientType.VIP, ClientType.NEWCOMER), created.getTypes());
        assertEquals(LocalDate.of(2026, 1, 15), created.getWorkStartDate());
    }

    @Test
    void applyPatchOverwritesTypesAndWorkStartDateOnlyWhenPresent() {
        Client existing = Client.builder()
                .id(5L)
                .kcrCode("AAA11111")
                .inn("123456789012")
                .organizationName("Организация")
                .workStartDate(LocalDate.of(2025, 6, 1))
                .build();
        existing.getTypes().add(ClientType.VIP);
        ClientUpsertCommand full = command("AAA11111")
                .clientTypes(Set.of(ClientType.TECH_PARTNER))
                .workStartDate(LocalDate.of(2026, 2, 1))
                .build();
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(existing));
        when(clientRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        clientUpsertService.apply(clientUpsertService.plan(List.of(full)), 5L, author);
        assertEquals(Set.of(ClientType.TECH_PARTNER), existing.getTypes());
        assertEquals(LocalDate.of(2026, 2, 1), existing.getWorkStartDate());

        clientUpsertService.apply(
                clientUpsertService.plan(List.of(command("AAA11111").build())), 6L, author);
        assertEquals(Set.of(ClientType.TECH_PARTNER), existing.getTypes());
        assertEquals(LocalDate.of(2026, 2, 1), existing.getWorkStartDate());

        verify(eventRepository).saveAll(eventsCaptor.capture());
        assertEquals(1, eventsCaptor.getValue().size());
    }

    @Test
    void applyWritesNoHistoryEventWhenUpdateChangesNothing() {
        Client existing = Client.builder()
                .id(5L)
                .kcrCode("AAA11111")
                .inn("123456789012")
                .kpp("123456789")
                .organizationName("Организация")
                .internalId("ЛИЦ-1")
                .kcrActive(Boolean.TRUE)
                .tariff("Базовый")
                .manager("Менеджер")
                .flags(List.of("Признак"))
                .workStartDate(LocalDate.of(2025, 6, 1))
                .build();
        existing.getTypes().add(ClientType.NEWCOMER);
        existing.getTypes().add(ClientType.VIP);
        ClientUpsertCommand command = command("AAA11111")
                .kpp("123456789")
                .internalId("ЛИЦ-1")
                .clientTypes(Set.of(ClientType.VIP, ClientType.NEWCOMER))
                .kcrActive(Boolean.TRUE)
                .tariff("Базовый")
                .manager("Менеджер")
                .flags(List.of("Признак"))
                .workStartDate(LocalDate.of(2025, 6, 1))
                .build();
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(existing));
        when(clientRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        clientUpsertService.apply(clientUpsertService.plan(List.of(command)), 7L, author);

        verify(eventRepository, never()).saveAll(any());
    }

    @Test
    void applyWritesSingleEventListingChangedLabelsForUpdatedClient() {
        Client existing = Client.builder()
                .id(5L)
                .kcrCode("AAA11111")
                .inn("123456789012")
                .organizationName("Организация")
                .workStartDate(LocalDate.of(2025, 6, 1))
                .build();
        existing.getTypes().add(ClientType.VIP);
        ClientUpsertCommand command = command("AAA11111")
                .clientTypes(Set.of(ClientType.TECH_PARTNER))
                .manager("Менеджер")
                .workStartDate(LocalDate.of(2026, 2, 1))
                .build();
        when(clientRepository.findByKcrCodeIn(List.of("AAA11111"))).thenReturn(List.of(existing));
        when(clientRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(eventRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));

        clientUpsertService.apply(clientUpsertService.plan(List.of(command)), 7L, author);

        verify(eventRepository).saveAll(eventsCaptor.capture());
        List<ClientEvent> events = eventsCaptor.getValue();
        assertEquals(1, events.size());
        assertEquals(ClientEventType.IMPORT, events.get(0).getType());
        assertEquals(
                "Импорт клиентов (загрузка №7): обновлён (изменены: тип клиента, ФИО менеджера, дата начала работы)",
                events.get(0).getComment());
    }

    @Test
    void planSkipsNewClientWithoutRequiredCard() {
        ClientUpsertCommand command =
                ClientUpsertCommand.builder().kcrCode("AAA11111").build();

        ClientUpsertService.ClientImportPlan plan = clientUpsertService.plan(List.of(command));

        assertEquals(ImportRowAction.SKIPPED, plan.rows().get(0).action());
        assertTrue(plan.rows().get(0).message().contains("INN"));
    }

    private ClientUpsertCommand.ClientUpsertCommandBuilder command(String kcrCode) {
        return ClientUpsertCommand.builder()
                .kcrCode(kcrCode)
                .inn("123456789012")
                .organizationName("Организация");
    }
}

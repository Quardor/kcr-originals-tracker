package ru.quard0r.kcrbackend.clients;

import jakarta.persistence.criteria.JoinType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.quard0r.kcrbackend.clients.dto.ClientResponse;
import ru.quard0r.kcrbackend.clients.dto.ClientsOverviewResponse;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.repository.ClientRepository;
import ru.quard0r.kcrbackend.snapshots.dto.SnapshotResponse;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.repository.DocumentTransferSnapshotRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ClientAnalyticsService {

    private static final int SNAPSHOT_CLIENT_ID_CHUNK_SIZE = 1000;

    private final ClientRepository clientRepository;
    private final DocumentTransferSnapshotRepository snapshotRepository;
    private final BusinessDateService businessDateService;

    @Transactional(readOnly = true)
    public ClientsOverviewResponse getOverview()
    {
        List<Client> clients = clientRepository.findAll(fetchAssignee(), Sort.by(Sort.Direction.ASC, "id"));
        return ClientsOverviewResponse.from(mapClients(clients), loadSnapshots(clients));
    }

    private Specification<Client> fetchAssignee()
    {
        return (root, query, cb) -> {
            if (query != null)
            {
                root.fetch("assignee", JoinType.LEFT);
            }
            return cb.conjunction();
        };
    }

    private List<ClientResponse> mapClients(List<Client> clients)
    {
        LocalDate today = businessDateService.today();
        return clients.stream().map(client -> ClientResponse.from(client, today)).toList();
    }

    private List<SnapshotResponse> loadSnapshots(List<Client> clients)
    {
        List<SnapshotResponse> snapshots = new ArrayList<>();
        for (int start = 0; start < clients.size(); start += SNAPSHOT_CLIENT_ID_CHUNK_SIZE)
        {
            List<Long> chunkIds = clients.subList(start, Math.min(start + SNAPSHOT_CLIENT_ID_CHUNK_SIZE, clients.size()))
                    .stream()
                    .map(Client::getId)
                    .toList();
            snapshotRepository.findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(chunkIds)
                    .forEach(snapshot -> snapshots.add(
                            SnapshotResponse.from(snapshot, snapshot.getClient().getId())));
        }
        return snapshots;
    }
}

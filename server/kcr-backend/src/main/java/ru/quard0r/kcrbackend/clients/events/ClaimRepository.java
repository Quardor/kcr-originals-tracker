package ru.quard0r.kcrbackend.clients.events;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ClaimRepository extends JpaRepository<Claim, Long> {

    List<Claim> findByClientIdOrderByIdAsc(Long clientId);

    Page<Claim> findByStatusIn(Collection<ClaimStatus> statuses, Pageable pageable);

    @Query("SELECT c.client.id, COUNT(c) FROM Claim c WHERE c.client.id IN :clientIds"
            + " AND c.status IN :statuses GROUP BY c.client.id")
    List<Object[]> countByClientIdInAndStatusInGroupByClientId(
            @Param("clientIds") Collection<Long> clientIds,
            @Param("statuses") Collection<ClaimStatus> statuses);
}

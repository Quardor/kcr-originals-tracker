package ru.quard0r.kcrbackend.clients.events;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SanctionRepository extends JpaRepository<Sanction, Long> {

    List<Sanction> findByClaimIdInOrderByIdAsc(Collection<Long> claimIds);
}

package ru.quard0r.kcrbackend.clients.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.WorkStage;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ClientRepository extends JpaRepository<Client, Long>, JpaSpecificationExecutor<Client> {

    Optional<Client> findByKcrCode(String kcrCode);

    boolean existsByKcrCode(String kcrCode);

    List<Client> findByKcrCodeIn(Collection<String> kcrCodes);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Client c SET c.assignee.id = :userId, c.stage = :targetStage"
            + " WHERE c.id = :clientId AND c.assignee IS NULL"
            + " AND c.stage = ru.quard0r.kcrbackend.clients.model.WorkStage.IN_POOL")
    int takeIfFreeInPool(@Param("clientId") Long clientId, @Param("userId") Long userId,
            @Param("targetStage") WorkStage targetStage);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE clients SET assignee_id = NULL WHERE assignee_id = :userId RETURNING id",
            nativeQuery = true)
    List<Long> releaseAllFromUserReturningIds(@Param("userId") Long userId);

    @Query("SELECT c FROM Client c LEFT JOIN FETCH c.assignee WHERE c.id IN :clientIds")
    List<Client> findAllByIdWithAssignee(@Param("clientIds") Collection<Long> clientIds);
}

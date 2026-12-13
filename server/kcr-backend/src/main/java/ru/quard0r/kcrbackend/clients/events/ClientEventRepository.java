package ru.quard0r.kcrbackend.clients.events;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ClientEventRepository extends JpaRepository<ClientEvent, Long> {

    @Query(
            value = "SELECT e FROM ClientEvent e JOIN FETCH e.author"
                    + " WHERE e.client.id = :clientId ORDER BY e.createdAt DESC, e.id DESC",
            countQuery = "SELECT count(e) FROM ClientEvent e WHERE e.client.id = :clientId")
    Page<ClientEvent> findByClientIdWithAuthor(@Param("clientId") Long clientId, Pageable pageable);

    @Query(
            value = "SELECT e FROM ClientEvent e JOIN FETCH e.author"
                    + " WHERE e.client.id = :clientId AND e.type = :type"
                    + " ORDER BY e.createdAt DESC, e.id DESC",
            countQuery = "SELECT count(e) FROM ClientEvent e WHERE e.client.id = :clientId AND e.type = :type")
    Page<ClientEvent> findByClientIdAndTypeWithAuthor(
            @Param("clientId") Long clientId, @Param("type") ClientEventType type, Pageable pageable);

    @Query("SELECT e FROM ClientEvent e JOIN FETCH e.author"
            + " WHERE e.type = :type AND e.comment LIKE concat(:commentPrefix, '%')"
            + " AND e.createdAt >= coalesce(:from, e.createdAt)"
            + " AND (cast(:to as Instant) IS NULL OR e.createdAt < :to)"
            + " ORDER BY e.createdAt DESC, e.id DESC")
    List<ClientEvent> findTakeEventsByCreatedAtRange(
            @Param("type") ClientEventType type,
            @Param("commentPrefix") String commentPrefix,
            @Param("from") Instant from,
            @Param("to") Instant to);
}

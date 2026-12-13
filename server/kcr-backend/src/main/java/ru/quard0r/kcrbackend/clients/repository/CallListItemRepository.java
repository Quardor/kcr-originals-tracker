package ru.quard0r.kcrbackend.clients.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import ru.quard0r.kcrbackend.clients.model.CallListItem;

public interface CallListItemRepository extends JpaRepository<CallListItem, Long> {
    @Query(
            value = "SELECT c FROM CallListItem c JOIN FETCH c.client LEFT JOIN FETCH c.client.assignee "
                    + "JOIN FETCH c.createdBy ORDER BY c.position ASC, c.id ASC",
            countQuery = "SELECT count(c) FROM CallListItem c")
    Page<CallListItem> findAllWithClientsOrderByPositionAsc(Pageable pageable);

    @Query("SELECT count(c) FROM CallListItem c WHERE c.client.assignee IS NOT NULL")
    long countByClientAssigneeNotNull();

    @Modifying
    @Query("DELETE FROM CallListItem")
    void deleteAllFast();
}

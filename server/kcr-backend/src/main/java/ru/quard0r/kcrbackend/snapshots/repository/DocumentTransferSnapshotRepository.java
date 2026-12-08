package ru.quard0r.kcrbackend.snapshots.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface DocumentTransferSnapshotRepository extends JpaRepository<DocumentTransferSnapshot, Long>
{
    List<DocumentTransferSnapshot> findByClientIdOrderBySnapshotDateAscIdAsc(Long clientId);

    Optional<DocumentTransferSnapshot> findTopByClientIdOrderBySnapshotDateDescIdDesc(Long clientId);

    List<DocumentTransferSnapshot> findByClientIdAndReportingPeriodOrderBySnapshotDateAscIdAsc(
            Long clientId, String reportingPeriod);

    @Query("SELECT s FROM DocumentTransferSnapshot s WHERE s.client.id IN :clientIds")
    List<DocumentTransferSnapshot> findByClientIdIn(@Param("clientIds") Collection<Long> clientIds);

    @Query("SELECT s FROM DocumentTransferSnapshot s WHERE s.client.id IN :clientIds " +
           "ORDER BY s.client.id ASC, s.snapshotDate ASC, s.id ASC")
    List<DocumentTransferSnapshot> findByClientIdInOrderByClientIdAscSnapshotDateAscIdAsc(
            @Param("clientIds") Collection<Long> clientIds);

    List<DocumentTransferSnapshot>
    findByClientIdInAndSnapshotDateGreaterThanEqualOrderByClientIdAscSnapshotDateAscIdAsc(
            Collection<Long> clientIds, LocalDate from);

    List<DocumentTransferSnapshot> findByClientIdInAndSnapshotDateLessThanEqualOrderByClientIdAscSnapshotDateAscIdAsc(
            Collection<Long> clientIds, LocalDate to);

    @Query("SELECT s FROM DocumentTransferSnapshot s WHERE s.client.id IN :clientIds " +
           "AND s.snapshotDate >= :from AND s.snapshotDate <= :to " +
           "ORDER BY s.client.id ASC, s.snapshotDate ASC, s.id ASC")
    List<DocumentTransferSnapshot> findByClientIdInAndSnapshotDateBetweenOrderByClientIdAscSnapshotDateAscIdAsc(
            @Param("clientIds") Collection<Long> clientIds,
            @Param("from") LocalDate from,
            @Param("to") LocalDate to);
}

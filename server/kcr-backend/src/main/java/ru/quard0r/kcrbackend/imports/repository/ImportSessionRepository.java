package ru.quard0r.kcrbackend.imports.repository;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.quard0r.kcrbackend.imports.model.ImportSession;
import ru.quard0r.kcrbackend.imports.model.ImportSessionStatus;

import java.util.Optional;

public interface ImportSessionRepository extends JpaRepository<ImportSession, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ImportSession s where s.id = :id")
    Optional<ImportSession> findByIdForUpdate(@Param("id") Long id);

    @Override
    @EntityGraph(attributePaths = {"createdBy", "appliedBy", "rejectedBy"})
    Page<ImportSession> findAll(Pageable pageable);

    @EntityGraph(attributePaths = {"createdBy", "appliedBy", "rejectedBy"})
    Page<ImportSession> findByStatus(ImportSessionStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"createdBy", "appliedBy", "rejectedBy"})
    Page<ImportSession> findByCreatedById(Long createdById, Pageable pageable);

    @EntityGraph(attributePaths = {"createdBy", "appliedBy", "rejectedBy"})
    Page<ImportSession> findByStatusAndCreatedById(ImportSessionStatus status, Long createdById, Pageable pageable);
}

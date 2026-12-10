package ru.quard0r.kcrbackend.imports.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.quard0r.kcrbackend.imports.model.ImportRow;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;

public interface ImportRowRepository extends JpaRepository<ImportRow, Long> {

    List<ImportRow> findBySessionIdOrderByRowNoAsc(Long sessionId);

    Page<ImportRow> findBySessionIdOrderByRowNoAsc(Long sessionId, Pageable pageable);

    Page<ImportRow> findBySessionIdAndActionInOrderByRowNoAsc(
            Long sessionId, Collection<ImportRowAction> actions, Pageable pageable);

    Optional<ImportRow> findBySessionIdAndId(Long sessionId, Long id);

    boolean existsBySessionIdAndKcrCodeAndActionNotAndIdNot(
            Long sessionId, String kcrCode, ImportRowAction action, Long id);

    List<ImportRow> findBySessionIdAndSheetAndExcelRowAndActionAndIdNot(
            Long sessionId, String sheet, Integer excelRow, ImportRowAction action, Long id);

    @Modifying
    @Query("delete from ImportRow r where r.session.id = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);
}

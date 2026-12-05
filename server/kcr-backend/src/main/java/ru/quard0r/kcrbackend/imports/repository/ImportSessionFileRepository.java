package ru.quard0r.kcrbackend.imports.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.quard0r.kcrbackend.imports.model.ImportSessionFile;

import java.util.Optional;

public interface ImportSessionFileRepository extends JpaRepository<ImportSessionFile, Long> {

    Optional<ImportSessionFile> findBySessionId(Long sessionId);

    @Modifying
    @Query("delete from ImportSessionFile f where f.session.id = :sessionId")
    void deleteBySessionId(@Param("sessionId") Long sessionId);
}

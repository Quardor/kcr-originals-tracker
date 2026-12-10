package ru.quard0r.kcrbackend.emails.repository;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.quard0r.kcrbackend.emails.model.EmailDraft;

public interface EmailDraftRepository extends JpaRepository<EmailDraft, Long> {

    List<EmailDraft> findTop20ByClientIdOrderByCreatedAtDescIdDesc(Long clientId);
}

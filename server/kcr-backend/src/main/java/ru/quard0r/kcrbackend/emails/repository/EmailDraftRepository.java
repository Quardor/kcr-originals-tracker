package ru.quard0r.kcrbackend.emails.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import ru.quard0r.kcrbackend.emails.model.EmailDraft;

import java.util.List;

public interface EmailDraftRepository extends JpaRepository<EmailDraft, Long> {

    List<EmailDraft> findTop20ByClientIdOrderByCreatedAtDescIdDesc(Long clientId);
}

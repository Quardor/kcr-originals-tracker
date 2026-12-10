package ru.quard0r.kcrbackend.emails.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import ru.quard0r.kcrbackend.emails.model.EmailTemplate;

public interface EmailTemplateRepository extends JpaRepository<EmailTemplate, Long> {

    Optional<EmailTemplate> findByCode(String code);
}

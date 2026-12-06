package ru.quard0r.kcrbackend.emails.model;

import jakarta.persistence.*;
import lombok.*;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.users.model.User;

import java.time.Instant;

@Entity
@Table(name = "email_drafts")
@Getter @Setter @AllArgsConstructor @NoArgsConstructor @Builder
public class EmailDraft {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Column(name = "template_code", nullable = false, length = 64)
    private String templateCode;

    @Column(name = "recipient_email", nullable = false)
    private String recipientEmail;

    @Column(nullable = false, columnDefinition = "text")
    private String subject;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private EmailDraftStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "sent_at")
    private Instant sentAt;
}

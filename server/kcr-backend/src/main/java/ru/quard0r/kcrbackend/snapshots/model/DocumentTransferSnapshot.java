package ru.quard0r.kcrbackend.snapshots.model;

import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.*;
import ru.quard0r.kcrbackend.clients.model.Client;

@Entity
@Table(
        name = "document_transfer_snapshots",
        indexes =
                @Index(
                        name = "idx_document_transfer_snapshots_client_period_date",
                        columnList = "client_id, reporting_period, snapshot_date"))
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class DocumentTransferSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "document_transfer_snapshots_seq")
    @SequenceGenerator(
            name = "document_transfer_snapshots_seq",
            sequenceName = "document_transfer_snapshots_seq",
            allocationSize = 50)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Column(nullable = false)
    private String reportingPeriod;

    @Column(nullable = false)
    private LocalDate snapshotDate;

    private Integer totalDocuments;

    @Column(nullable = false)
    private Integer notTransferredDocuments;

    @Enumerated(EnumType.STRING)
    @Column(name = "dynamics_category")
    private DynamicsCategory dynamicsCategory;

    @Column(name = "previous_not_transferred")
    private Integer previousNotTransferred;
}

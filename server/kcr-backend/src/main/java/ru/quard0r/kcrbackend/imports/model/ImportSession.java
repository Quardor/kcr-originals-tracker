package ru.quard0r.kcrbackend.imports.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import ru.quard0r.kcrbackend.users.model.User;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

@Entity
@Table(name = "import_session")
@Getter @Setter @AllArgsConstructor @NoArgsConstructor @Builder
public class ImportSession {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "import_type", nullable = false, length = 16)
    private ImportType importType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ImportSessionStatus status;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    @Column(name = "file_sha256", nullable = false, length = 64)
    private String fileSha256;

    @Column(name = "snapshot_date")
    private LocalDate snapshotDate;

    @Column(name = "reporting_period")
    private String reportingPeriod;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "skipped_sheets", columnDefinition = "varchar(255)[]")
    private List<String> skippedSheets;

    @Column(name = "rows_total", nullable = false)
    private int rowsTotal;

    @Column(name = "create_count", nullable = false)
    private int createCount;

    @Column(name = "update_count", nullable = false)
    private int updateCount;

    @Column(name = "unchanged_count", nullable = false)
    private int unchangedCount;

    @Column(name = "unmatched_count", nullable = false)
    private int unmatchedCount;

    @Column(name = "issue_count", nullable = false)
    private int issueCount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "duplicate_session_id")
    private ImportSession duplicateSession;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_id", nullable = false)
    private User createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "previewed_at", nullable = false)
    private Instant previewedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "applied_by_id")
    private User appliedBy;

    @Column(name = "applied_at")
    private Instant appliedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "rejected_by_id")
    private User rejectedBy;

    @Column(name = "rejected_at")
    private Instant rejectedAt;
}

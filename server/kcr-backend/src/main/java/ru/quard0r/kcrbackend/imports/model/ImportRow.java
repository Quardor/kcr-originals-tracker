package ru.quard0r.kcrbackend.imports.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "import_row")
@Getter @Setter @AllArgsConstructor @NoArgsConstructor @Builder
public class ImportRow {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "import_row_seq")
    @SequenceGenerator(name = "import_row_seq", sequenceName = "import_row_seq", allocationSize = 50)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false)
    private ImportSession session;

    @Column(name = "row_no", nullable = false)
    private int rowNo;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ImportRowAction action;

    private String kcrCode;

    @Column(name = "target_client_id")
    private Long targetClientId;

    private String sheet;

    @Column(name = "excel_row")
    private Integer excelRow;

    @Column(name = "excel_column")
    private String excelColumn;

    @Column(length = 1024)
    private String message;

    @Column(name = "resolved_total")
    private Integer resolvedTotal;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String payload;
}

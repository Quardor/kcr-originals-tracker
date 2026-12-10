package ru.quard0r.kcrbackend.imports.model;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "import_session_file")
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Builder
public class ImportSessionFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "session_id", nullable = false, unique = true)
    private ImportSession session;

    @Column(name = "content", nullable = false, columnDefinition = "bytea")
    private byte[] content;
}

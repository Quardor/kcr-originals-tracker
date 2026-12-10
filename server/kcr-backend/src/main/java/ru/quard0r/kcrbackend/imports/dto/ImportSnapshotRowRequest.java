package ru.quard0r.kcrbackend.imports.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Locale;
import ru.quard0r.kcrbackend.common.validation.KcrCode;

public record ImportSnapshotRowRequest(
        @NotBlank @KcrCode String kcrCode,
        @Min(0) Integer totalDocuments,
        @NotNull @Min(0) Integer notTransferredDocuments) {
    public ImportSnapshotRowRequest {
        if (kcrCode != null && !kcrCode.isBlank()) {
            kcrCode = kcrCode.trim().toUpperCase(Locale.ROOT);
        }
    }
}

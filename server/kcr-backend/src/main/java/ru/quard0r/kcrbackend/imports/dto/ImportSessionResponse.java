package ru.quard0r.kcrbackend.imports.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;
import ru.quard0r.kcrbackend.imports.model.ImportSession;
import ru.quard0r.kcrbackend.users.model.User;

@Builder
public record ImportSessionResponse(
        Long id,
        String importType,
        String status,
        String fileName,
        long fileSizeBytes,
        LocalDate snapshotDate,
        String reportingPeriod,
        List<String> skippedSheets,
        int rowsTotal,
        int createCount,
        int updateCount,
        int unchangedCount,
        int unmatchedCount,
        int issueCount,
        Long duplicateSessionId,
        Long createdById,
        String createdByDisplayName,
        Instant createdAt,
        Long appliedById,
        String appliedByDisplayName,
        Instant appliedAt,
        Long rejectedById,
        String rejectedByDisplayName,
        Instant rejectedAt) {
    public static ImportSessionResponse from(ImportSession session) {
        return ImportSessionResponse.builder()
                .id(session.getId())
                .importType(session.getImportType().name())
                .status(session.getStatus().name())
                .fileName(session.getFileName())
                .fileSizeBytes(session.getFileSize())
                .snapshotDate(session.getSnapshotDate())
                .reportingPeriod(session.getReportingPeriod())
                .skippedSheets(session.getSkippedSheets() == null ? List.of() : session.getSkippedSheets())
                .rowsTotal(session.getRowsTotal())
                .createCount(session.getCreateCount())
                .updateCount(session.getUpdateCount())
                .unchangedCount(session.getUnchangedCount())
                .unmatchedCount(session.getUnmatchedCount())
                .issueCount(session.getIssueCount())
                .duplicateSessionId(
                        session.getDuplicateSession() == null
                                ? null
                                : session.getDuplicateSession().getId())
                .createdById(userId(session.getCreatedBy()))
                .createdByDisplayName(displayName(session.getCreatedBy()))
                .createdAt(session.getCreatedAt())
                .appliedById(userId(session.getAppliedBy()))
                .appliedByDisplayName(displayName(session.getAppliedBy()))
                .appliedAt(session.getAppliedAt())
                .rejectedById(userId(session.getRejectedBy()))
                .rejectedByDisplayName(displayName(session.getRejectedBy()))
                .rejectedAt(session.getRejectedAt())
                .build();
    }

    private static Long userId(User user) {
        return user == null ? null : user.getId();
    }

    private static String displayName(User user) {
        return user == null ? null : user.getDisplayName();
    }
}

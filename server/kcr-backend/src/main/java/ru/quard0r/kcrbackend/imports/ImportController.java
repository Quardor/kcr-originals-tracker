package ru.quard0r.kcrbackend.imports;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.quard0r.kcrbackend.imports.dto.ImportSessionDetailResponse;
import ru.quard0r.kcrbackend.security.CustomUserDetails;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/import")
@RequiredArgsConstructor
public class ImportController {

    private final ImportSessionService importSessionService;

    @PostMapping("/clients/preview")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionDetailResponse> previewClients(
            @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.ok(importSessionService.createClientSession(file, userDetails.user()));
    }

    @PostMapping("/snapshots/preview")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionDetailResponse> previewSnapshots(
            @RequestParam("file") MultipartFile file,
            @RequestParam("snapshotDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate snapshotDate,
            @RequestParam("reportingPeriod") String reportingPeriod,
            @AuthenticationPrincipal CustomUserDetails userDetails)
    {
        return ResponseEntity.ok(importSessionService.createSnapshotSession(file, snapshotDate, reportingPeriod,
                userDetails.user()));
    }
}

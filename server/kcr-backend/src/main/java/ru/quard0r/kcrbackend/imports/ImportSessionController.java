package ru.quard0r.kcrbackend.imports;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.nio.charset.StandardCharsets;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.common.PageLimits;
import ru.quard0r.kcrbackend.common.PageResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportClientRowRequest;
import ru.quard0r.kcrbackend.imports.dto.ImportRowResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSessionDetailResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSessionResponse;
import ru.quard0r.kcrbackend.imports.dto.ImportSnapshotRowRequest;
import ru.quard0r.kcrbackend.imports.model.ImportRowAction;
import ru.quard0r.kcrbackend.imports.model.ImportSessionStatus;
import ru.quard0r.kcrbackend.security.CustomUserDetails;

@RestController
@RequestMapping("/api/v1/import/sessions")
@RequiredArgsConstructor
public class ImportSessionController {

    private final ImportSessionService importSessionService;

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PageResponse<ImportSessionResponse>> list(
            @RequestParam(required = false) ImportSessionStatus status,
            @RequestParam(defaultValue = "false") boolean mine,
            @AuthenticationPrincipal CustomUserDetails userDetails,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be >= 0") int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size must be >= 1")
                    @Max(value = PageLimits.MAX_PAGE_SIZE, message = "size must be <= " + PageLimits.MAX_PAGE_SIZE)
                    int size) {
        return ResponseEntity.ok(importSessionService.list(status, mine, userDetails.user(), page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionDetailResponse> detail(@PathVariable Long id) {
        return ResponseEntity.ok(importSessionService.detail(id));
    }

    @GetMapping("/{id}/rows")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PageResponse<ImportRowResponse>> rows(
            @PathVariable Long id,
            @RequestParam(required = false) List<ImportRowAction> action,
            @RequestParam(defaultValue = "0") @Min(value = 0, message = "page must be >= 0") int page,
            @RequestParam(defaultValue = "20")
                    @Min(value = 1, message = "size must be >= 1")
                    @Max(value = PageLimits.MAX_PAGE_SIZE, message = "size must be <= " + PageLimits.MAX_PAGE_SIZE)
                    int size) {
        return ResponseEntity.ok(importSessionService.rows(id, action, page, size));
    }

    @PutMapping("/{id}/rows/{rowId}/client")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportRowResponse> updateClientRow(
            @PathVariable Long id, @PathVariable Long rowId, @Valid @RequestBody ImportClientRowRequest request) {
        return ResponseEntity.ok(importSessionService.updateClientRow(id, rowId, request));
    }

    @PutMapping("/{id}/rows/{rowId}/snapshot")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportRowResponse> updateSnapshotRow(
            @PathVariable Long id, @PathVariable Long rowId, @Valid @RequestBody ImportSnapshotRowRequest request) {
        return ResponseEntity.ok(importSessionService.updateSnapshotRow(id, rowId, request));
    }

    @PostMapping("/{id}/apply")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionResponse> apply(
            @PathVariable Long id, @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(importSessionService.apply(id, userDetails.user()));
    }

    @PostMapping("/{id}/refresh")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionDetailResponse> refresh(@PathVariable Long id) {
        return ResponseEntity.ok(importSessionService.refresh(id));
    }

    @PostMapping("/{id}/discard")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ImportSessionResponse> discard(
            @PathVariable Long id, @AuthenticationPrincipal CustomUserDetails userDetails) {
        return ResponseEntity.ok(importSessionService.discard(id, userDetails.user()));
    }

    @GetMapping("/{id}/file")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> file(@PathVariable Long id) {
        ImportSessionService.ImportSessionFileDownload download = importSessionService.file(id);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(download.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header("Content-Disposition", disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(download.content());
    }
}

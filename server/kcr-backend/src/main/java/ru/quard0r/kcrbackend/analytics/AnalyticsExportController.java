package ru.quard0r.kcrbackend.analytics;

import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.analytics.dto.ExportRequest;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class AnalyticsExportController {
    private static final String XLSX_MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter FILE_NAME_TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final AnalyticsExportService analyticsExportService;

    @PostMapping("/export/xlsx")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> exportXlsx(@Valid @RequestBody ExportRequest request) {
        byte[] content = analyticsExportService.export(request);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(
                        request.kind() + "_" + FILE_NAME_TIMESTAMP.format(LocalDateTime.now()) + ".xlsx",
                        StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XLSX_MEDIA_TYPE))
                .header("Content-Disposition", disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(content);
    }
}

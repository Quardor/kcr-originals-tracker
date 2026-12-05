package ru.quard0r.kcrbackend.snapshots;

import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.snapshots.dto.ClientSnapshotsResponse;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/snapshots")
@RequiredArgsConstructor
public class SnapshotController
{

    private final SnapshotQueryService snapshotQueryService;

    @GetMapping
    public ResponseEntity<List<ClientSnapshotsResponse>> getSnapshots(
            @RequestParam List<Long> clientIds,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to)
    {
        return ResponseEntity.ok(snapshotQueryService.getSnapshots(clientIds, from, to));
    }
}

package ru.quard0r.kcrbackend.clients;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.clients.dto.ClientsOverviewResponse;

@RestController
@RequestMapping("/api/v1/clients")
@RequiredArgsConstructor
public class ClientAnalyticsController {

    private final ClientAnalyticsService clientAnalyticsService;

    @GetMapping("/overview")
    public ResponseEntity<ClientsOverviewResponse> getOverview()
    {
        return ResponseEntity.ok(clientAnalyticsService.getOverview());
    }
}

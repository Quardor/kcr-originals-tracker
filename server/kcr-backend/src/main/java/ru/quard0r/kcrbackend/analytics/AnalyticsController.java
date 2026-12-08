package ru.quard0r.kcrbackend.analytics;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsDynamicsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsOperatorsResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsSummaryResponse;
import ru.quard0r.kcrbackend.analytics.dto.AnalyticsTopDebtResponse;

@RestController
@RequestMapping("/api/v1/analytics")
@RequiredArgsConstructor
public class AnalyticsController
{
    private final AnalyticsService analyticsService;

    @GetMapping("/summary")
    public ResponseEntity<AnalyticsSummaryResponse> summary()
    {
        return ResponseEntity.ok(analyticsService.summary());
    }

    @GetMapping("/dynamics")
    public ResponseEntity<AnalyticsDynamicsResponse> dynamics()
    {
        return ResponseEntity.ok(analyticsService.dynamics());
    }

    @GetMapping("/top-debt")
    public ResponseEntity<AnalyticsTopDebtResponse> topDebt(@RequestParam(defaultValue = "10") int limit)
    {
        return ResponseEntity.ok(analyticsService.topDebt(limit));
    }

    @GetMapping("/operators")
    public ResponseEntity<AnalyticsOperatorsResponse> operators()
    {
        return ResponseEntity.ok(analyticsService.operators());
    }
}

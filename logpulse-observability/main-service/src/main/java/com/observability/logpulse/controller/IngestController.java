package com.observability.logpulse.controller;

import com.observability.logpulse.service.MetricsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Simulates a log ingest endpoint.
 * No logs are saved — we only bump Micrometer counters (the real-world pattern).
 * Hit this from Postman with:
 *   POST /ingest  { "user": "alice", "company": "acme" }
 */
@RestController
public class IngestController {

    private final MetricsService metricsService;

    public IngestController(MetricsService metricsService) {
        this.metricsService = metricsService;
    }

    @PostMapping("/ingest")
    public ResponseEntity<Map<String, String>> ingest(@RequestBody Map<String, String> payload) {
        String user = payload.getOrDefault("user", "unknown");
        String company = payload.getOrDefault("company", "unknown");

        // This is the core — increment counters, don't store logs
        metricsService.recordLog(user, company);

        return ResponseEntity.ok(Map.of(
                "status", "accepted",
                "user", user,
                "company", company
        ));
    }

    /**
     * Custom RPM endpoint for the Kubernetes HPA custom-metrics adapter.
     * Returns current requests per minute as a simple JSON value.
     */
    @GetMapping("/metrics/rpm")
    public ResponseEntity<Map<String, Object>> rpm() {
        return ResponseEntity.ok(Map.of(
                "metric", "requests_per_minute",
                "value", metricsService.getCurrentRpm()
        ));
    }
}

package com.observability.logpulse.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Central metrics service — mirrors the real-world pattern where we never store
 * raw logs, we only increment Micrometer counters keyed by (user, company).
 *
 * Also tracks a sliding-window RPM (requests per minute) for HPA scaling.
 */
@Service
public class MetricsService {

    private final MeterRegistry registry;

    // Cache counters so we don't re-create them on every request
    private final ConcurrentHashMap<String, Counter> counterCache = new ConcurrentHashMap<>();

    // RPM tracking: count requests in the current 60-second window
    private final AtomicLong windowRequestCount = new AtomicLong(0);
    private volatile long windowStartMillis = System.currentTimeMillis();

    // Stores the most recently completed RPM value
    private volatile double lastCompletedRpm = 0;

    public MetricsService(MeterRegistry registry) {
        this.registry = registry;

        // Register a gauge so Prometheus can scrape RPM directly
        registry.gauge("logpulse_rpm", this, MetricsService::getCurrentRpm);
    }

    /**
     * Called on every /ingest POST — increments the per-user counter and
     * bumps the RPM window counter.
     */
    public void recordLog(String user, String company) {
        String key = user + "|" + company;

        // Get-or-create a counter tagged with user + company
        Counter counter = counterCache.computeIfAbsent(key, k ->
                Counter.builder("logpulse_logs_total")
                        .description("Total ingested log events")
                        .tag("user", user)
                        .tag("company", company)
                        .register(registry)
        );
        counter.increment();

        // Bump RPM window
        rollWindowIfNeeded();
        windowRequestCount.incrementAndGet();
    }

    /**
     * Returns the current requests-per-minute estimate.
     * If the window hasn't completed yet, extrapolates from elapsed time.
     */
    public double getCurrentRpm() {
        rollWindowIfNeeded();

        long elapsed = System.currentTimeMillis() - windowStartMillis;
        long count = windowRequestCount.get();

        if (elapsed < 1000) {
            // Window just started — return last completed RPM to avoid spikes
            return lastCompletedRpm;
        }

        // Extrapolate current partial window to a full minute
        return (count * 60_000.0) / elapsed;
    }

    /**
     * If 60 seconds have passed, roll the window: save the completed RPM,
     * reset the counter, and start a new window.
     */
    private void rollWindowIfNeeded() {
        long now = System.currentTimeMillis();
        long elapsed = now - windowStartMillis;

        if (elapsed >= 60_000) {
            lastCompletedRpm = windowRequestCount.get(); // count in 60s ≈ RPM
            windowRequestCount.set(0);
            windowStartMillis = now;
        }
    }
}

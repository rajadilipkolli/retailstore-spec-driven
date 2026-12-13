package com.example.retailstore.performance;

import java.time.Duration;

/** Configurable load and threshold values shared by protocol scenarios and reports. */
public record PerformanceRunConfiguration(
        String baseUrl,
        String runnerToken,
        int users,
        Duration ramp,
        Duration steadyState,
        int p95LimitMs,
        int p99LimitMs) {

    /** Reads the approved full-run defaults, allowing command-line overrides. */
    public static PerformanceRunConfiguration fromSystemProperties() {
        return new PerformanceRunConfiguration(
                required("performance.baseUrl"),
                required("performance.runnerToken"),
                positiveInt("performance.users", 100),
                Duration.ofSeconds(positiveInt("performance.rampSeconds", 30)),
                Duration.ofSeconds(positiveInt("performance.durationSeconds", 300)),
                positiveInt("performance.p95Ms", 3_000),
                positiveInt("performance.p99Ms", 5_000));
    }

    private static String required(String property) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Required performance property is missing: " + property);
        }
        return value;
    }

    private static int positiveInt(String property, int defaultValue) {
        String raw = System.getProperty(property);
        int value = raw == null ? defaultValue : Integer.parseInt(raw);
        if (value <= 0) {
            throw new IllegalArgumentException(property + " must be positive.");
        }
        return value;
    }
}

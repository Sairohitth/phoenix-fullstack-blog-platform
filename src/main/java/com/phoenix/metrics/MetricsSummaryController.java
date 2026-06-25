package com.phoenix.metrics;

import com.phoenix.filter.RequestTimingFilter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight metrics endpoint exposed at GET /api/metrics/summary.
 * Returns live request counters collected by RequestTimingFilter.
 * Useful for smoke-testing and quick dashboards during demos.
 */
@RestController
@RequestMapping("/api/metrics")
public class MetricsSummaryController {

    @GetMapping("/summary")
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("totalRequests",       RequestTimingFilter.getTotalRequests());
        m.put("totalErrors",         RequestTimingFilter.getTotalErrors());
        m.put("avgLatencyMs",        String.format("%.2f", RequestTimingFilter.getAvgLatencyMs()));
        m.put("maxLatencyMs",        RequestTimingFilter.getMaxLatencyMs());
        m.put("requestsPerSecond",   String.format("%.2f", RequestTimingFilter.getRequestsPerSecond()));
        double errorRate = RequestTimingFilter.getTotalRequests() == 0 ? 0.0
                : 100.0 * RequestTimingFilter.getTotalErrors() / RequestTimingFilter.getTotalRequests();
        m.put("errorRatePct",        String.format("%.2f", errorRate));
        return m;
    }
}

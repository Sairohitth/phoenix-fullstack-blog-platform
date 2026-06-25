package com.phoenix.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.lang.NonNull;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Servlet filter that measures and logs API request duration in milliseconds.
 * Adds an X-Response-Time header to every response for client-side visibility.
 * Also maintains running counters for total requests, errors, and cumulative latency
 * so the /actuator/metrics endpoint can expose live throughput / error-rate data.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTimingFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RequestTimingFilter.class);

    // ── In-process metric accumulators ──────────────────────────────────────
    private static final LongAdder totalRequests   = new LongAdder();
    private static final LongAdder totalErrors     = new LongAdder();
    private static final LongAdder totalLatencyMs  = new LongAdder();
    private static final AtomicLong maxLatencyMs   = new AtomicLong(0);
    private static final AtomicLong startEpochMs   = new AtomicLong(System.currentTimeMillis());

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain)
            throws ServletException, IOException {

        long start = System.currentTimeMillis();

        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = System.currentTimeMillis() - start;

            // ── Accumulate metrics ──────────────────────────────────────────
            totalRequests.increment();
            totalLatencyMs.add(durationMs);
            maxLatencyMs.updateAndGet(prev -> Math.max(prev, durationMs));

            int status = response.getStatus();
            if (status >= 400) {
                totalErrors.increment();
            }

            // ── Response header ─────────────────────────────────────────────
            response.setHeader("X-Response-Time", durationMs + "ms");

            // ── Structured log line (easily grep-able / parseable) ───────────
            log.info("HTTP_METRIC method={} uri={} status={} duration_ms={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    status,
                    durationMs);
        }
    }

    // ── Static helpers for reporting / tests ────────────────────────────────

    public static long getTotalRequests()  { return totalRequests.sum(); }
    public static long getTotalErrors()    { return totalErrors.sum(); }
    public static long getMaxLatencyMs()   { return maxLatencyMs.get(); }

    /** Average latency across all observed requests (ms). */
    public static double getAvgLatencyMs() {
        long total = totalRequests.sum();
        return total == 0 ? 0.0 : (double) totalLatencyMs.sum() / total;
    }

    /** Requests per second since the filter was first loaded. */
    public static double getRequestsPerSecond() {
        long elapsed = System.currentTimeMillis() - startEpochMs.get();
        if (elapsed <= 0) return 0;
        return totalRequests.sum() / (elapsed / 1000.0);
    }

    /** Reset all counters (useful for test isolation). */
    public static void reset() {
        totalRequests.reset();
        totalErrors.reset();
        totalLatencyMs.reset();
        maxLatencyMs.set(0);
        startEpochMs.set(System.currentTimeMillis());
    }
}

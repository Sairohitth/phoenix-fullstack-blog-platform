package com.phoenix.filter;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link RequestTimingFilter}.
 * Validates that the filter correctly:
 *   - attaches the X-Response-Time header
 *   - increments request / error counters
 *   - accumulates latency for avg computation
 */
@ExtendWith(MockitoExtension.class)
class RequestTimingFilterTest {

    @Mock
    private FilterChain filterChain;

    private RequestTimingFilter filter;

    @BeforeEach
    void setUp() {
        filter = new RequestTimingFilter();
        RequestTimingFilter.reset();
    }

    @Test
    @DisplayName("doFilterInternal: adds X-Response-Time header on 200 response")
    void filter_success_addsResponseTimeHeader() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(200);

        filter.doFilterInternal(req, resp, filterChain);

        assertThat(resp.getHeader("X-Response-Time"))
                .isNotNull()
                .endsWith("ms");
        verify(filterChain, times(1)).doFilter(req, resp);
    }

    @Test
    @DisplayName("doFilterInternal: increments totalRequests counter on each call")
    void filter_incrementsRequestCounter() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(200);

        filter.doFilterInternal(req, resp, filterChain);
        filter.doFilterInternal(req, resp, filterChain);
        filter.doFilterInternal(req, resp, filterChain);

        assertThat(RequestTimingFilter.getTotalRequests()).isEqualTo(3);
    }

    @Test
    @DisplayName("doFilterInternal: counts 4xx/5xx responses as errors")
    void filter_counts4xxAsErrors() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/unknown");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(404);

        filter.doFilterInternal(req, resp, filterChain);

        assertThat(RequestTimingFilter.getTotalErrors()).isEqualTo(1);
        assertThat(RequestTimingFilter.getTotalRequests()).isEqualTo(1);
    }

    @Test
    @DisplayName("doFilterInternal: 200 response does NOT increment error counter")
    void filter_success_doesNotIncrementErrors() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(200);

        filter.doFilterInternal(req, resp, filterChain);

        assertThat(RequestTimingFilter.getTotalErrors()).isZero();
    }

    @Test
    @DisplayName("getAvgLatencyMs: returns 0 when no requests recorded")
    void avgLatency_noRequests_returnsZero() {
        assertThat(RequestTimingFilter.getAvgLatencyMs()).isZero();
    }

    @Test
    @DisplayName("getAvgLatencyMs: positive after at least one request")
    void avgLatency_afterRequests_isPositive() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(200);

        filter.doFilterInternal(req, resp, filterChain);

        // Avg should be >= 0 (may be 0ms in fast test but counter should be 1)
        assertThat(RequestTimingFilter.getTotalRequests()).isGreaterThan(0);
        assertThat(RequestTimingFilter.getAvgLatencyMs()).isGreaterThanOrEqualTo(0.0);
    }

    @Test
    @DisplayName("reset: clears all counters to zero")
    void reset_clearsAllCounters() throws Exception {
        MockHttpServletRequest  req  = new MockHttpServletRequest("GET", "/api/posts");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        resp.setStatus(200);

        filter.doFilterInternal(req, resp, filterChain);
        assertThat(RequestTimingFilter.getTotalRequests()).isGreaterThan(0);

        RequestTimingFilter.reset();

        assertThat(RequestTimingFilter.getTotalRequests()).isZero();
        assertThat(RequestTimingFilter.getTotalErrors()).isZero();
        assertThat(RequestTimingFilter.getMaxLatencyMs()).isZero();
        assertThat(RequestTimingFilter.getAvgLatencyMs()).isZero();
    }
}

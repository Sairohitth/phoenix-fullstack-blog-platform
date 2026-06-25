/**
 * Phoenix Blog Platform — k6 Load Test Suite
 * ============================================
 * Scenarios:
 *   1. smoke        — 1 VU, 30s  (sanity check, cold-start baseline)
 *   2. ramp_up      — ramp to 50 VUs over 1 min, hold 2 min (warm response times)
 *   3. peak         — 100 VUs for 1 min (peak load)
 *   4. stress       — ramp to 500 VUs, find breaking point
 *   5. soak         — 50 VUs for 10 min (memory leak / drift check)
 *
 * Run all:  k6 run load-tests/load-test.js
 * Run one:  k6 run --env SCENARIO=smoke load-tests/load-test.js
 * HTML report: k6 run --out json=load-tests/results.json load-tests/load-test.js
 *
 * Requires: k6 (https://k6.io/docs/getting-started/installation/)
 *           Install on macOS: brew install k6
 *
 * SLAs enforced (test fails if violated):
 *   - p95 response time  < 500 ms
 *   - error rate         < 1 %
 *   - p99 response time  < 1000 ms
 */

import http from 'k6/http';
import { check, sleep, group } from 'k6';
import { Trend, Rate, Counter } from 'k6/metrics';

// ── Custom metrics ────────────────────────────────────────────────────────────
const authLatency    = new Trend('auth_latency_ms',    true);
const postListLatency = new Trend('post_list_latency_ms', true);
const postGetLatency  = new Trend('post_get_latency_ms',  true);
const errorRate      = new Rate('error_rate');
const totalErrors    = new Counter('total_errors');

// ── Configuration ──────────────────────────────────────────────────────────────
const BASE_URL    = __ENV.BASE_URL    || 'http://localhost:8080';
const SCENARIO    = __ENV.SCENARIO    || 'ramp_up';
const TEST_EMAIL  = `loadtest_${Date.now()}@example.com`;
const TEST_PASS   = 'LoadTest@123';

// ── Thresholds (SLAs) ─────────────────────────────────────────────────────────
export const options = {
  thresholds: {
    // Overall HTTP request latency
    'http_req_duration':         ['p(95)<500', 'p(99)<1000'],
    // Per-endpoint latency
    'auth_latency_ms':           ['p(95)<600', 'avg<300'],
    'post_list_latency_ms':      ['p(95)<400', 'avg<200'],
    'post_get_latency_ms':       ['p(95)<350', 'avg<150'],
    // Error rate SLA
    'error_rate':                ['rate<0.01'],
    // HTTP failures
    'http_req_failed':           ['rate<0.01'],
  },

  scenarios: {
    // ── 1. Smoke (single user, verify everything works) ──────────────────
    smoke: {
      executor: 'constant-vus',
      vus: 1,
      duration: '30s',
      tags: { scenario: 'smoke' },
      exec: 'defaultScenario',
    },

    // ── 2. Ramp-up (typical daily traffic simulation) ─────────────────────
    ramp_up: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '30s', target: 10 },
        { duration: '1m',  target: 50 },
        { duration: '2m',  target: 50 },
        { duration: '30s', target: 0  },
      ],
      tags: { scenario: 'ramp_up' },
      exec: 'defaultScenario',
    },

    // ── 3. Peak (100 concurrent users) ───────────────────────────────────
    peak: {
      executor: 'constant-vus',
      vus: 100,
      duration: '1m',
      tags: { scenario: 'peak' },
      exec: 'defaultScenario',
      startTime: '5m',
    },

    // ── 4. Stress (ramp to 500 VUs to find breaking point) ───────────────
    stress: {
      executor: 'ramping-vus',
      startVUs: 50,
      stages: [
        { duration: '1m', target: 100 },
        { duration: '1m', target: 200 },
        { duration: '1m', target: 500 },
        { duration: '1m', target: 0   },
      ],
      tags: { scenario: 'stress' },
      exec: 'stressScenario',
      startTime: '7m',
    },

    // ── 5. Soak (look for memory leaks / drift over 10 min) ──────────────
    soak: {
      executor: 'constant-vus',
      vus: 50,
      duration: '10m',
      tags: { scenario: 'soak' },
      exec: 'defaultScenario',
      startTime: '12m',
    },
  },
};

// ── Helpers ───────────────────────────────────────────────────────────────────
const JSON_HEADERS = { 'Content-Type': 'application/json' };

function registerAndLogin(email, password) {
  // Register (ignore 409 Conflict if already exists from a previous iteration)
  http.post(`${BASE_URL}/api/auth/register`, JSON.stringify({
    email, password, name: 'Load Test User',
  }), { headers: JSON_HEADERS });

  const loginStart = Date.now();
  const loginRes = http.post(`${BASE_URL}/api/auth/login`, JSON.stringify({
    email, password,
  }), { headers: JSON_HEADERS });
  authLatency.add(Date.now() - loginStart);

  const ok = check(loginRes, {
    'login status 200': (r) => r.status === 200,
    'login has token':  (r) => r.json('data.token') !== '',
  });
  if (!ok) {
    errorRate.add(1);
    totalErrors.add(1);
    return null;
  }
  errorRate.add(0);
  return loginRes.json('data.token');
}

// ── Main scenario (smoke / ramp_up / peak / soak) ────────────────────────────
export function defaultScenario() {
  const email = `vuser_${__VU}_${__ITER}@loadtest.com`;
  const token = registerAndLogin(email, TEST_PASS);
  if (!token) return;

  const authHeaders = {
    'Content-Type': 'application/json',
    'Authorization': `Bearer ${token}`,
  };

  group('Post List', () => {
    const start = Date.now();
    const res = http.get(`${BASE_URL}/api/posts?page=0&size=6&sort=newest`, { headers: JSON_HEADERS });
    postListLatency.add(Date.now() - start);

    const ok = check(res, {
      'posts list 200': (r) => r.status === 200,
      'has content':    (r) => Array.isArray(r.json('data.content')),
      'has x-response-time header': (r) => r.headers['X-Response-Time'] !== undefined,
    });
    errorRate.add(ok ? 0 : 1);
    if (!ok) totalErrors.add(1);
    sleep(0.2);
  });

  group('Post Search', () => {
    const res = http.get(`${BASE_URL}/api/posts?search=spring&page=0&size=6`, { headers: JSON_HEADERS });
    check(res, { 'search 200': (r) => r.status === 200 });
    sleep(0.1);
  });

  group('Create Post', () => {
    const body = JSON.stringify({
      title:   `Load Test Post ${__VU}-${__ITER}`,
      content: 'This is a load test post generated by k6.',
      isPremium: false,
      price: 0,
      tags: ['load-test'],
      saveAsDraft: false,
    });
    const res = http.post(`${BASE_URL}/api/posts`, body, { headers: authHeaders });
    const ok = check(res, { 'create post 201': (r) => r.status === 201 });
    errorRate.add(ok ? 0 : 1);
    if (!ok) totalErrors.add(1);

    // Read back the created post if it succeeded
    if (ok) {
      const postId = res.json('data.id');
      const getStart = Date.now();
      const getRes = http.get(`${BASE_URL}/api/posts/${postId}`, { headers: JSON_HEADERS });
      postGetLatency.add(Date.now() - getStart);
      check(getRes, { 'get post 200': (r) => r.status === 200 });
    }
    sleep(0.3);
  });

  group('Trending Posts', () => {
    const res = http.get(`${BASE_URL}/api/posts/trending?page=0&size=6`, { headers: JSON_HEADERS });
    check(res, { 'trending 200': (r) => r.status === 200 });
    sleep(0.1);
  });
}

// ── Stress scenario (read-only to prevent DB saturation) ─────────────────────
export function stressScenario() {
  group('Read-Only Stress', () => {
    const start = Date.now();
    const res = http.get(`${BASE_URL}/api/posts?page=0&size=6`, { headers: JSON_HEADERS });
    postListLatency.add(Date.now() - start);

    const ok = check(res, { 'stress posts 200': (r) => r.status === 200 });
    errorRate.add(ok ? 0 : 1);
    if (!ok) totalErrors.add(1);
    sleep(0.05);
  });
}

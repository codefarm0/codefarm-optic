package in.codefarm.optic.query;

import java.time.Duration;

/**
 * Totals across all endpoints.
 *
 * @param requests total requests
 * @param perSecond average throughput
 * @param p50 median latency
 * @param p95 95th percentile latency
 * @param p99 99th percentile latency
 * @param errorRate server error rate in {@code [0, 1]}
 * @param clientErrors 4xx responses
 * @param serverErrors 5xx responses
 */
public record OverviewTotals(
        long requests,
        double perSecond,
        Duration p50,
        Duration p95,
        Duration p99,
        double errorRate,
        long clientErrors,
        long serverErrors) {}

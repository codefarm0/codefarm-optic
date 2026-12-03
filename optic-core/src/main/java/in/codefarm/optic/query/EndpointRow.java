package in.codefarm.optic.query;

import in.codefarm.optic.model.EndpointKey;
import java.time.Duration;

/**
 * One endpoint's RED numbers over a time range.
 *
 * @param endpoint method and route
 * @param requests total requests
 * @param perMinute average requests per minute
 * @param p50 median latency
 * @param p95 95th percentile latency
 * @param p99 99th percentile latency
 * @param errorRate server error rate in {@code [0, 1]}
 * @param clientErrors 4xx responses
 * @param serverErrors 5xx responses
 */
public record EndpointRow(
        EndpointKey endpoint,
        long requests,
        double perMinute,
        Duration p50,
        Duration p95,
        Duration p99,
        double errorRate,
        long clientErrors,
        long serverErrors) {

    static EndpointRow of(EndpointKey endpoint, HttpStats stats, TimeRange range) {
        return new EndpointRow(
                endpoint,
                stats.requests(),
                stats.perSecond(range.lengthSeconds()) * 60,
                stats.p50(),
                stats.p95(),
                stats.p99(),
                stats.errorRate(),
                stats.clientErrors(),
                stats.serverErrors());
    }
}

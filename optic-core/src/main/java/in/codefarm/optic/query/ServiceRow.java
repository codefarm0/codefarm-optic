package in.codefarm.optic.query;

import java.time.Duration;

/**
 * One service that reports to this Optic.
 *
 * @param name application name
 * @param requests requests in the range
 * @param perMinute average requests per minute
 * @param p95 95th percentile latency
 * @param errorRate server error rate in {@code [0, 1]}
 * @param serverErrors 5xx responses
 * @param activeInstances instances heard from in the last minute
 * @param silence time since the last contact with any instance
 */
public record ServiceRow(
        String name,
        long requests,
        double perMinute,
        Duration p95,
        double errorRate,
        long serverErrors,
        int activeInstances,
        Duration silence) {

    public boolean isActive() {
        return activeInstances > 0;
    }
}

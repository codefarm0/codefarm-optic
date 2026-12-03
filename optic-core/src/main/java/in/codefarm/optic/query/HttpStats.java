package in.codefarm.optic.query;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.histogram.Percentiles;
import in.codefarm.optic.model.HttpBucket;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * RED numbers for a set of HTTP buckets.
 *
 * @param requests total requests
 * @param clientErrors 4xx responses
 * @param serverErrors 5xx responses and unhandled exceptions
 * @param latency merged latency histogram
 * @param exceptions exception simple class name to count
 */
public record HttpStats(
        long requests, long clientErrors, long serverErrors, LatencyHistogram latency, Map<String, Long> exceptions) {

    public static final HttpStats EMPTY = new HttpStats(0, 0, 0, LatencyHistogram.empty(), Map.of());

    public HttpStats {
        exceptions = Map.copyOf(exceptions);
    }

    public static HttpStats of(Iterable<HttpBucket> buckets) {
        long requests = 0;
        long clientErrors = 0;
        long serverErrors = 0;
        LatencyHistogram latency = LatencyHistogram.empty();
        Map<String, Long> exceptions = new HashMap<>();
        for (HttpBucket bucket : buckets) {
            requests += bucket.count();
            clientErrors += bucket.clientErrors();
            serverErrors += bucket.serverErrors();
            latency = latency.merge(bucket.latency());
            bucket.exceptions().forEach((type, count) -> exceptions.merge(type, count, Long::sum));
        }
        return new HttpStats(requests, clientErrors, serverErrors, latency, exceptions);
    }

    /** Server error rate in {@code [0, 1]}; client errors are reported separately. */
    public double errorRate() {
        return requests == 0 ? 0 : (double) serverErrors / requests;
    }

    public double clientErrorRate() {
        return requests == 0 ? 0 : (double) clientErrors / requests;
    }

    public double perSecond(double seconds) {
        return seconds <= 0 ? 0 : requests / seconds;
    }

    public Duration p50() {
        return Percentiles.value(latency, 0.5);
    }

    public Duration p95() {
        return Percentiles.value(latency, 0.95);
    }

    public Duration p99() {
        return Percentiles.value(latency, 0.99);
    }
}

package in.codefarm.optic.model;

import in.codefarm.optic.histogram.LatencyHistogram;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** One time bucket of HTTP data for one endpoint on one instance. */
public record HttpBucket(
        InstanceId instance,
        EndpointKey endpoint,
        Instant bucketStart,
        long count,
        long clientErrors,
        long serverErrors,
        Map<String, Long> exceptions,
        LatencyHistogram latency) {

    public HttpBucket {
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(endpoint, "endpoint");
        Objects.requireNonNull(bucketStart, "bucketStart");
        Objects.requireNonNull(latency, "latency");
        if (count < 0 || clientErrors < 0 || serverErrors < 0) {
            throw new IllegalArgumentException("Counts must not be negative");
        }
        exceptions = Map.copyOf(exceptions);
    }

    /**
     * Merges another bucket with the same instance, endpoint and start: a partial flush (LLD §8.1), or the instance
     * restarted within the bucket.
     */
    public HttpBucket merge(HttpBucket other) {
        if (!instance.isSameAs(other.instance)
                || !endpoint.equals(other.endpoint)
                || !bucketStart.equals(other.bucketStart)) {
            throw new IllegalArgumentException("Can only merge buckets of the same series and start");
        }
        Map<String, Long> mergedExceptions = new HashMap<>(exceptions);
        other.exceptions.forEach((type, n) -> mergedExceptions.merge(type, n, Long::sum));
        return new HttpBucket(
                instance.latest(other.instance),
                endpoint,
                bucketStart,
                count + other.count,
                clientErrors + other.clientErrors,
                serverErrors + other.serverErrors,
                mergedExceptions,
                latency.merge(other.latency));
    }
}

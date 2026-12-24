package in.codefarm.optic.model;

import in.codefarm.optic.histogram.LatencyHistogram;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One time bucket of calls from one service to another.
 *
 * @param caller application that made the calls
 * @param called application that was called, or the host if nothing is known about it
 * @param bucketStart start of the bucket
 * @param count number of calls
 * @param errors number of failed calls
 * @param latency durations measured by the caller
 * @param lastCall end of the latest call
 * @param latestTrace trace id of the latest call
 * @param failedTrace trace id of the latest failed call, if any
 * @param slowestTrace trace id of the slowest call
 */
public record ConnectionBucket(
        String caller,
        String called,
        Instant bucketStart,
        long count,
        long errors,
        LatencyHistogram latency,
        Instant lastCall,
        String latestTrace,
        @Nullable String failedTrace,
        String slowestTrace) {

    public ConnectionBucket {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(called, "called");
        Objects.requireNonNull(bucketStart, "bucketStart");
        Objects.requireNonNull(latency, "latency");
        Objects.requireNonNull(lastCall, "lastCall");
        Objects.requireNonNull(latestTrace, "latestTrace");
        Objects.requireNonNull(slowestTrace, "slowestTrace");
        if (count < 0 || errors < 0 || errors > count) {
            throw new IllegalArgumentException("Require 0 <= errors <= count");
        }
    }

    /** Merges another bucket with the same caller, called service and start. */
    public ConnectionBucket merge(ConnectionBucket other) {
        if (!caller.equals(other.caller) || !called.equals(other.called) || !bucketStart.equals(other.bucketStart)) {
            throw new IllegalArgumentException("Can only merge buckets of the same connection and start");
        }
        ConnectionBucket later = other.lastCall.isBefore(lastCall) ? this : other;
        ConnectionBucket earlier = later == this ? other : this;
        return new ConnectionBucket(
                caller,
                called,
                bucketStart,
                count + other.count,
                errors + other.errors,
                latency.merge(other.latency),
                later.lastCall,
                later.latestTrace,
                later.failedTrace != null ? later.failedTrace : earlier.failedTrace,
                other.latency.maxMicros() > latency.maxMicros() ? other.slowestTrace : slowestTrace);
    }
}

package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.Outcome;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates HTTP signals into per-endpoint time buckets on the flusher thread. Every flush emits all open buckets;
 * a bucket that keeps receiving data is emitted again on the next flush and merged by the store.
 */
final class HttpAggregator {

    private final long resolutionMillis;
    private final Map<BucketKey, Accumulator> open = new HashMap<>();

    HttpAggregator(Duration resolution) {
        this.resolutionMillis = resolution.toMillis();
    }

    void add(HttpSignal signal) {
        long start = Math.floorDiv(signal.epochMillis(), resolutionMillis) * resolutionMillis;
        open.computeIfAbsent(new BucketKey(signal.endpoint(), start), key -> new Accumulator())
                .add(signal);
    }

    List<HttpBucket> drain(InstanceId instance) {
        List<HttpBucket> buckets = new ArrayList<>(open.size());
        open.forEach((key, acc) -> buckets.add(acc.toBucket(instance, key)));
        open.clear();
        return buckets;
    }

    /** Drops open buckets that started before the given time; returns how many. */
    int discardBefore(Instant oldest) {
        int before = open.size();
        open.keySet().removeIf(key -> key.startMillis() < oldest.toEpochMilli());
        return before - open.size();
    }

    private record BucketKey(EndpointKey endpoint, long startMillis) {}

    private static final class Accumulator {
        private long count;
        private long clientErrors;
        private long serverErrors;
        private final Map<String, Long> exceptions = new HashMap<>();
        private final LatencyHistogram.Recorder latency = new LatencyHistogram.Recorder();

        void add(HttpSignal signal) {
            count++;
            switch (Outcome.ofStatus(signal.status())) {
                case CLIENT_ERROR -> clientErrors++;
                case SERVER_ERROR -> serverErrors++;
                case SUCCESS -> {}
            }
            if (signal.exceptionType() != null) {
                exceptions.merge(signal.exceptionType(), 1L, Long::sum);
            }
            latency.recordNanos(signal.durationNanos());
        }

        HttpBucket toBucket(InstanceId instance, BucketKey key) {
            return new HttpBucket(
                    instance,
                    key.endpoint(),
                    Instant.ofEpochMilli(key.startMillis()),
                    count,
                    clientErrors,
                    serverErrors,
                    exceptions,
                    latency.snapshot());
        }
    }
}

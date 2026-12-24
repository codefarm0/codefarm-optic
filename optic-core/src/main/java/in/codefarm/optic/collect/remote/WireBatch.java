package in.codefarm.optic.collect.remote;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Body of one ingest request (LLD §20.4). Separate from the model, so the model can change without breaking older
 * senders. Within a protocol version fields may only be added; every field may be missing when reading.
 *
 * @param sender random id of the sending Optic, new on every start
 * @param sequence rises by one with every batch of a sender, so a repeated batch is recognised
 * @param instance the instance the records come from
 * @param http HTTP buckets
 * @param business business metric samples
 * @param spans finished spans
 * @param logs log records
 */
record WireBatch(
        @Nullable String sender,
        long sequence,
        @Nullable Instance instance,
        @Nullable List<Http> http,
        @Nullable List<Business> business,
        @Nullable List<Span> spans,
        @Nullable List<Log> logs) {

    record Instance(
            @Nullable String application,
            @Nullable String host,
            int port,
            long startedAtMillis,
            @Nullable String version,
            @Nullable String opticVersion,
            long resolutionMillis) {}

    /** @param buckets pairs of bucket index and count; most buckets are empty */
    record Histogram(long @Nullable [] buckets, long sumMicros, long maxMicros) {}

    record Http(
            @Nullable String method,
            @Nullable String route,
            long startMillis,
            long count,
            long clientErrors,
            long serverErrors,
            @Nullable Map<String, Long> exceptions,
            @Nullable Histogram latency) {}

    record Business(
            @Nullable String name,
            @Nullable String type,
            @Nullable Map<String, String> tags,
            long startMillis,
            double value,
            @Nullable Histogram timing) {}

    record Span(
            @Nullable String traceId,
            @Nullable String spanId,
            @Nullable String parentSpanId,
            @Nullable String name,
            @Nullable String kind,
            long startNanos,
            long durationNanos,
            @Nullable String status,
            @Nullable String errorType,
            @Nullable String errorMessage,
            @Nullable Map<String, String> attributes) {}

    record Log(
            long timeNanos,
            @Nullable String level,
            @Nullable String logger,
            @Nullable String thread,
            @Nullable String message,
            @Nullable String traceId,
            @Nullable String spanId,
            @Nullable String errorType,
            @Nullable String stackTrace) {}
}

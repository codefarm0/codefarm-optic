package in.codefarm.optic.testing;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public final class Fixtures {

    public static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");
    public static final InstanceId INSTANCE_A = new InstanceId("shop", "host-a", 8080, T0.minusSeconds(3600));
    public static final InstanceId INSTANCE_B = new InstanceId("shop", "host-b", 8080, T0.minusSeconds(3600));
    public static final InstanceId PAYMENTS = new InstanceId("payments", "host-a", 8081, T0.minusSeconds(3600));
    public static final EndpointKey GET_ORDERS = new EndpointKey("GET", "/api/orders/{id}");
    public static final EndpointKey POST_ORDERS = new EndpointKey("POST", "/api/orders");

    private Fixtures() {}

    public static LatencyHistogram latencies(long... millis) {
        var recorder = new LatencyHistogram.Recorder();
        for (long ms : millis) {
            recorder.recordMicros(ms * 1000);
        }
        return recorder.snapshot();
    }

    public static HttpBucket bucket(
            InstanceId instance, EndpointKey endpoint, Instant start, long count, long... millis) {
        return new HttpBucket(instance, endpoint, start, count, 0, 0, Map.of(), latencies(millis));
    }

    public static SpanRecord span(
            String traceId, String spanId, @Nullable String parentId, Instant start, long durationMillis) {
        return span(traceId, spanId, parentId, start, durationMillis, SpanStatus.OK);
    }

    public static SpanRecord span(
            String traceId,
            String spanId,
            @Nullable String parentId,
            Instant start,
            long durationMillis,
            SpanStatus status) {
        return new SpanRecord(
                traceId,
                spanId,
                parentId,
                "span-" + spanId,
                parentId == null ? SpanKind.SERVER : SpanKind.INTERNAL,
                INSTANCE_A,
                start,
                Duration.ofMillis(durationMillis),
                status,
                null,
                null,
                parentId == null ? Map.of("http.route", "/api/orders/{id}") : Map.of());
    }

    /** The same span, reported by another instance. */
    public static SpanRecord from(InstanceId instance, SpanRecord span) {
        return new SpanRecord(
                span.traceId(),
                span.spanId(),
                span.parentSpanId(),
                span.name(),
                span.kind(),
                instance,
                span.start(),
                span.duration(),
                span.status(),
                span.errorType(),
                span.errorMessage(),
                span.attributes());
    }

    public static LogRecord log(Instant at, LogLevel level, String message, @Nullable String traceId) {
        return log(INSTANCE_A, at, level, message, traceId);
    }

    public static LogRecord log(
            InstanceId instance, Instant at, LogLevel level, String message, @Nullable String traceId) {
        return new LogRecord(at, instance, level, "com.shop.OrderService", "main", message, traceId, null, null, null);
    }
}

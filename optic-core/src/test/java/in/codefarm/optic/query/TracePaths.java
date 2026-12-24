package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.T0;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.spi.TraceDetail;
import in.codefarm.optic.store.spi.TraceSummary;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Builds traces for request path tests; times are milliseconds after the start of the trace. */
final class TracePaths {

    private final List<SpanRecord> spans = new ArrayList<>();
    private InstanceId instance = INSTANCE_A;

    static TracePaths request(long millis, String status) {
        return new TracePaths()
                .span(
                        "http",
                        null,
                        "http post /api/orders",
                        SpanKind.SERVER,
                        0,
                        millis,
                        null,
                        Map.of("status", status));
    }

    static TracePaths failedRequest(long millis, String status) {
        return new TracePaths()
                .span("http", null, "http post /api/orders", SpanKind.SERVER, 0, millis, "", Map.of("status", status));
    }

    TracePaths from(InstanceId other) {
        instance = other;
        return this;
    }

    TracePaths component(String id, String parent, String name, long at, long millis) {
        return component(id, parent, name, at, millis, null);
    }

    TracePaths component(String id, String parent, String name, long at, long millis, @Nullable String error) {
        return span(
                id,
                parent,
                name,
                SpanKind.INTERNAL,
                at,
                millis,
                error,
                Map.of(SpanRecord.COMPONENT_ATTRIBUTE, "service", "code.function.name", "com.shop." + name));
    }

    TracePaths call(String id, String parent, String host, long at, long millis, @Nullable String error) {
        return span(id, parent, "http get", SpanKind.CLIENT, at, millis, error, Map.of("client.name", host));
    }

    TracePaths span(
            String id,
            @Nullable String parent,
            String name,
            SpanKind kind,
            long at,
            long millis,
            @Nullable String error,
            Map<String, String> attributes) {
        spans.add(new SpanRecord(
                "t1",
                id,
                parent,
                name,
                kind,
                instance,
                T0.plusMillis(at),
                Duration.ofMillis(millis),
                error == null ? SpanStatus.OK : SpanStatus.ERROR,
                error == null || error.isEmpty() ? null : error,
                error == null || error.isEmpty() ? null : "it broke",
                new HashMap<>(attributes)));
        return this;
    }

    RequestPath path() {
        SpanRecord root = spans.getFirst();
        var summary = new TraceSummary(
                "t1",
                root.name(),
                null,
                root.start(),
                root.duration(),
                root.status(),
                spans.size(),
                root.instance(),
                List.of());
        return RequestPathBuilder.build(new TraceDetail(summary, spans));
    }

    /** With all the space it needs and every service open. */
    static FlowOptions wide(boolean all) {
        return new FlowOptions(10_000, OpenServices.all(), all);
    }
}

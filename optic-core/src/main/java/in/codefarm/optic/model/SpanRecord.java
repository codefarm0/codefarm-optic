package in.codefarm.optic.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A finished span. Attribute limits (32 attributes, 256 chars per value) are applied by the span mapper. */
public record SpanRecord(
        String traceId,
        String spanId,
        @Nullable String parentSpanId,
        String name,
        SpanKind kind,
        InstanceId instance,
        Instant start,
        Duration duration,
        SpanStatus status,
        @Nullable String errorType,
        @Nullable String errorMessage,
        Map<String, String> attributes) {

    /** Present on spans Optic creates for application components; the value is the component type (LLD §19.4). */
    public static final String COMPONENT_ATTRIBUTE = "optic.component";

    public static final int MAX_ATTRIBUTES = 32;
    public static final int MAX_ATTRIBUTE_VALUE_LENGTH = 256;

    public SpanRecord {
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(spanId, "spanId");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(duration, "duration");
        Objects.requireNonNull(status, "status");
        attributes = Map.copyOf(attributes);
    }

    /** The same span at another time. */
    public SpanRecord startingAt(Instant newStart) {
        return newStart.equals(start)
                ? this
                : new SpanRecord(
                        traceId,
                        spanId,
                        parentSpanId,
                        name,
                        kind,
                        instance,
                        newStart,
                        duration,
                        status,
                        errorType,
                        errorMessage,
                        attributes);
    }

    public Instant end() {
        return start.plus(duration);
    }

    public boolean isError() {
        return status == SpanStatus.ERROR;
    }

    public boolean isComponent() {
        return attributes.containsKey(COMPONENT_ATTRIBUTE);
    }
}

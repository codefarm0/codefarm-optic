package in.codefarm.optic.collect.trace;

import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Maps OpenTelemetry {@link SpanData} to Optic's {@link SpanRecord}: caps attributes (32 keys, 256 chars), redacts
 * sensitive keys, strips query strings from URLs and normalises the HTTP route (LLD §5, §8.3, §11).
 */
public final class SpanMapper {

    public static final String ROUTE_ATTRIBUTE = "http.route";
    static final String REDACTED = "***";
    private static final String MICROMETER_ROUTE_ATTRIBUTE = "uri";
    private static final String MICROMETER_EXCEPTION_ATTRIBUTE = "exception";
    private static final Set<String> URL_ATTRIBUTES = Set.of("http.url", "url.full", "http.target");
    private static final Set<String> DROPPED_ATTRIBUTES = Set.of("url.query");
    private static final List<String> STATUS_ATTRIBUTES =
            List.of("http.response.status_code", "http.status_code", "status");
    private static final AttributeKey<String> EXCEPTION_TYPE = AttributeKey.stringKey("exception.type");
    private static final AttributeKey<String> EXCEPTION_MESSAGE = AttributeKey.stringKey("exception.message");

    private final InstanceIdentity identity;
    private final Pattern redactedKeys;

    public SpanMapper(InstanceIdentity identity, Pattern redactedKeys) {
        this.identity = identity;
        this.redactedKeys = redactedKeys;
    }

    public SpanRecord map(SpanData span) {
        Map<String, String> attributes = attributes(span);
        EventData exception = exceptionEvent(span);
        String errorType = errorType(exception, attributes);
        return new SpanRecord(
                span.getTraceId(),
                span.getSpanId(),
                span.getParentSpanContext().isValid() ? span.getParentSpanId() : null,
                span.getName(),
                kind(span.getKind()),
                identity.current(),
                Instant.ofEpochSecond(0, span.getStartEpochNanos()),
                Duration.ofNanos(Math.max(0, span.getEndEpochNanos() - span.getStartEpochNanos())),
                status(span.getStatus().getStatusCode(), errorType, isServerError(span, attributes)),
                errorType,
                errorMessage(span, exception),
                attributes);
    }

    private Map<String, String> attributes(SpanData span) {
        Map<String, String> result = new LinkedHashMap<>();
        span.getAttributes().forEach((key, value) -> {
            if (result.size() < SpanRecord.MAX_ATTRIBUTES && !DROPPED_ATTRIBUTES.contains(key.getKey())) {
                result.put(key.getKey(), value(key.getKey(), String.valueOf(value)));
            }
        });
        String micrometerRoute = result.get(MICROMETER_ROUTE_ATTRIBUTE);
        if (!result.containsKey(ROUTE_ATTRIBUTE)
                && micrometerRoute != null
                && span.getKind() == io.opentelemetry.api.trace.SpanKind.SERVER) {
            if (result.size() >= SpanRecord.MAX_ATTRIBUTES) {
                result.remove(result.keySet().iterator().next());
            }
            result.put(ROUTE_ATTRIBUTE, micrometerRoute);
        }
        return result;
    }

    private String value(String key, String value) {
        if (redactedKeys.matcher(key).matches()) {
            return REDACTED;
        }
        String safe = URL_ATTRIBUTES.contains(key) ? stripQuery(value) : value;
        return truncate(safe, SpanRecord.MAX_ATTRIBUTE_VALUE_LENGTH);
    }

    private static @Nullable EventData exceptionEvent(SpanData span) {
        for (EventData event : span.getEvents()) {
            if ("exception".equals(event.getName())) {
                return event;
            }
        }
        return null;
    }

    private static @Nullable String errorType(@Nullable EventData exception, Map<String, String> attributes) {
        if (exception != null) {
            String type = exception.getAttributes().get(EXCEPTION_TYPE);
            if (type != null && !type.isBlank()) {
                return simpleName(type);
            }
        }
        String micrometerException = attributes.get(MICROMETER_EXCEPTION_ATTRIBUTE);
        return micrometerException == null || micrometerException.equalsIgnoreCase("none") ? null : micrometerException;
    }

    private static @Nullable String errorMessage(SpanData span, @Nullable EventData exception) {
        String message = exception == null ? null : exception.getAttributes().get(EXCEPTION_MESSAGE);
        if (message == null || message.isBlank()) {
            message = span.getStatus().getDescription();
        }
        return message == null || message.isBlank() ? null : truncate(message, SpanRecord.MAX_ATTRIBUTE_VALUE_LENGTH);
    }

    private static SpanStatus status(StatusCode code, @Nullable String errorType, boolean serverError) {
        return switch (code) {
            case ERROR -> SpanStatus.ERROR;
            case OK -> SpanStatus.OK;
            case UNSET -> errorType != null || serverError ? SpanStatus.ERROR : SpanStatus.UNSET;
        };
    }

    /** A server span that answered 5xx failed, even when an exception handler produced the response. */
    private static boolean isServerError(SpanData span, Map<String, String> attributes) {
        if (span.getKind() != io.opentelemetry.api.trace.SpanKind.SERVER) {
            return false;
        }
        for (String key : STATUS_ATTRIBUTES) {
            String status = attributes.get(key);
            if (status != null && status.length() == 3 && status.charAt(0) == '5') {
                return true;
            }
        }
        return false;
    }

    private static SpanKind kind(io.opentelemetry.api.trace.SpanKind kind) {
        return switch (kind) {
            case SERVER -> SpanKind.SERVER;
            case CLIENT -> SpanKind.CLIENT;
            case PRODUCER -> SpanKind.PRODUCER;
            case CONSUMER -> SpanKind.CONSUMER;
            case INTERNAL -> SpanKind.INTERNAL;
        };
    }

    static String simpleName(String className) {
        int separator = Math.max(className.lastIndexOf('.'), className.lastIndexOf('$'));
        return separator < 0 ? className : className.substring(separator + 1);
    }

    private static String stripQuery(String url) {
        int query = url.indexOf('?');
        return query < 0 ? url : url.substring(0, query);
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}

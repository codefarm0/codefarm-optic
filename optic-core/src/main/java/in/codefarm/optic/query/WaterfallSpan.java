package in.codefarm.optic.query;

import in.codefarm.optic.model.NetworkTarget;
import in.codefarm.optic.model.SpanKind;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * One span positioned in the trace waterfall; the UI only sets CSS left and width from these numbers.
 *
 * @param spanId span id
 * @param parentSpanId parent span id, if any
 * @param name span name
 * @param kind span kind
 * @param depth nesting depth, 0 for the root
 * @param start span start
 * @param duration span duration
 * @param offsetPercent start relative to the trace start, as % of the trace duration
 * @param widthPercent duration as % of the trace duration
 * @param error whether the span failed
 * @param errorType exception simple class name, if any
 * @param errorMessage exception message, if any
 * @param attributes span attributes sorted by key
 */
public record WaterfallSpan(
        String spanId,
        @Nullable String parentSpanId,
        String name,
        SpanKind kind,
        int depth,
        Instant start,
        Duration duration,
        double offsetPercent,
        double widthPercent,
        boolean error,
        @Nullable String errorType,
        @Nullable String errorMessage,
        Map<String, String> attributes) {

    public WaterfallSpan {
        attributes = Collections.unmodifiableMap(new TreeMap<>(attributes));
    }

    /** Called host when the span is a network call. */
    public @Nullable String target() {
        return NetworkTarget.of(kind, name, attributes);
    }

    /** CSS for the span bar, e.g. {@code left:12.50%;width:40.00%}. */
    public String barStyle() {
        return String.format(Locale.ROOT, "left:%.2f%%;width:%.2f%%", offsetPercent, widthPercent);
    }

    /** CSS indentation for the span name. */
    public String indentStyle() {
        return "padding-left:" + (depth * 14) + "px";
    }
}

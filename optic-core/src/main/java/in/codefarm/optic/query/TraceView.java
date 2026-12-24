package in.codefarm.optic.query;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Everything the trace detail page shows.
 *
 * @param summary trace summary
 * @param spans spans in tree order with waterfall geometry
 * @param path the same spans as steps of the request
 * @param incomplete whether a span names a parent that is not stored
 * @param logs log records of this trace, oldest first
 */
public record TraceView(
        TraceRow summary, List<WaterfallSpan> spans, RequestPath path, boolean incomplete, List<LogLine> logs) {

    /** OpenTelemetry holds spans for up to 5 seconds; then sender and receiver each flush every 2 seconds by default. */
    private static final Duration ARRIVAL_TIME = Duration.ofSeconds(10);

    public TraceView {
        spans = List.copyOf(spans);
        logs = List.copyOf(logs);
    }

    /** Whether more spans are likely to come: services report at different times (LLD §20.7). */
    public boolean isArriving(Instant now) {
        return incomplete
                && Duration.between(summary.start().plus(summary.duration()), now)
                                .compareTo(ARRIVAL_TIME)
                        < 0;
    }

    public Optional<WaterfallSpan> span(@Nullable String spanId) {
        return spans.stream().filter(span -> span.spanId().equals(spanId)).findFirst();
    }

    /** The span to show first: the requested one, else the deepest failed span, else the one the headline is about. */
    public WaterfallSpan selected(@Nullable String spanId) {
        return span(spanId)
                .or(() ->
                        spans.stream().filter(WaterfallSpan::error).max(Comparator.comparingInt(WaterfallSpan::depth)))
                .or(() -> span(path.headline().step().spanId()))
                .orElse(spans.getFirst());
    }

    /** Like {@link #selected}, but starts with the service the headline is about if there are several (LLD §19.7). */
    public WaterfallSpan selectedInFlow(@Nullable String spanId) {
        return span(spanId)
                .or(() -> path.visits().size() > 1 ? span(path.mainVisit().id()) : Optional.empty())
                .orElseGet(() -> selected(spanId));
    }
}

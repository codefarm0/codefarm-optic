package in.codefarm.optic.query;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Everything the trace detail page shows.
 *
 * @param summary trace summary
 * @param spans spans in tree order with waterfall geometry
 * @param logs log records of this trace, oldest first
 */
public record TraceView(TraceRow summary, List<WaterfallSpan> spans, List<LogLine> logs) {

    public TraceView {
        spans = List.copyOf(spans);
        logs = List.copyOf(logs);
    }

    public Optional<WaterfallSpan> span(@Nullable String spanId) {
        return spans.stream().filter(span -> span.spanId().equals(spanId)).findFirst();
    }

    /** The span to show first: the requested one, else the deepest failed span, else the root. */
    public WaterfallSpan selected(@Nullable String spanId) {
        return span(spanId)
                .or(() ->
                        spans.stream().filter(WaterfallSpan::error).max(Comparator.comparingInt(WaterfallSpan::depth)))
                .orElse(spans.getFirst());
    }
}

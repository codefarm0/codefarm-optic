package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.SpanRecord;
import java.util.List;

/**
 * A trace with its spans.
 *
 * @param summary trace summary
 * @param spans spans sorted by start time
 */
public record TraceDetail(TraceSummary summary, List<SpanRecord> spans) {

    /** Copies the span list. */
    public TraceDetail {
        spans = List.copyOf(spans);
    }
}

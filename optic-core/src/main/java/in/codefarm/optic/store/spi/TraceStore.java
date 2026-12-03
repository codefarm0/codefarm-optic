package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.SpanRecord;
import java.util.List;
import java.util.Optional;

/**
 * Stores spans grouped by trace.
 *
 * <p>Writes are batched from a single flusher thread and must not throw for transient failures. Spans of one trace
 * may arrive across several writes (child spans usually finish before their root). The store owns retention and
 * should prefer keeping error and slow traces over ordinary ones.
 */
public interface TraceStore {

    /**
     * Writes finished spans.
     *
     * @param spans spans to write
     */
    void write(List<SpanRecord> spans);

    /**
     * Searches trace summaries.
     *
     * @param search filters and limit
     * @return matching traces, most recent first
     */
    List<TraceSummary> findTraces(TraceSearch search);

    /**
     * Loads one trace with all its stored spans.
     *
     * @param traceId trace id
     * @return the trace, or empty if unknown or evicted
     */
    Optional<TraceDetail> findTrace(String traceId);
}

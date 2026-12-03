package in.codefarm.optic.query;

import in.codefarm.optic.store.spi.TraceSummary;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One trace in a list.
 *
 * @param traceId trace id
 * @param rootName name of the root span
 * @param route HTTP route of the root span, if any
 * @param start trace start
 * @param duration trace duration
 * @param error whether any span failed
 * @param spanCount number of spans
 * @param instanceKey instance of the root span
 */
public record TraceRow(
        String traceId,
        String rootName,
        @Nullable String route,
        Instant start,
        Duration duration,
        boolean error,
        int spanCount,
        String instanceKey) {

    static TraceRow of(TraceSummary summary) {
        return new TraceRow(
                summary.traceId(),
                summary.rootName(),
                summary.route(),
                summary.start(),
                summary.duration(),
                summary.isError(),
                summary.spanCount(),
                summary.instance().key());
    }
}

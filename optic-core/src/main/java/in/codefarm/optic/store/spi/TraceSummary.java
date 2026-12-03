package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanStatus;
import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Summary of one trace.
 *
 * @param traceId trace id
 * @param rootName name of the root span
 * @param route HTTP route of the root span, if any
 * @param start start of the earliest span
 * @param duration time from the earliest span start to the latest span end
 * @param status {@link SpanStatus#ERROR} if any span failed, otherwise the root status
 * @param spanCount number of stored spans
 * @param instance instance of the root span
 */
public record TraceSummary(
        String traceId,
        String rootName,
        @Nullable String route,
        Instant start,
        Duration duration,
        SpanStatus status,
        int spanCount,
        InstanceId instance) {

    /**
     * Whether the trace contains a failed span.
     *
     * @return {@code true} for error traces
     */
    public boolean isError() {
        return status == SpanStatus.ERROR;
    }
}

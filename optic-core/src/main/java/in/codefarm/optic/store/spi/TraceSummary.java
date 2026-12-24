package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Summary of one trace.
 *
 * @param traceId trace id
 * @param rootName name of the root span
 * @param route HTTP route of the root span, if any
 * @param start start of the earliest span of the root's instance
 * @param duration time from there to the latest span end of the same instance; other instances may have other clocks
 * @param status {@link SpanStatus#ERROR} if any span failed, otherwise the root status
 * @param spanCount number of stored spans
 * @param instance instance of the root span
 * @param requests every HTTP request in the trace, the root's first; more than one when services call each other
 */
public record TraceSummary(
        String traceId,
        String rootName,
        @Nullable String route,
        Instant start,
        Duration duration,
        SpanStatus status,
        int spanCount,
        InstanceId instance,
        List<Request> requests) {

    /** Copies the requests. */
    public TraceSummary {
        requests = List.copyOf(requests);
    }

    /**
     * Whether the trace contains a failed span.
     *
     * @return {@code true} for error traces
     */
    public boolean isError() {
        return status == SpanStatus.ERROR;
    }

    /**
     * One request handled by a service.
     *
     * @param instance instance that handled it
     * @param route HTTP route, if known
     */
    public record Request(InstanceId instance, @Nullable String route) {}
}

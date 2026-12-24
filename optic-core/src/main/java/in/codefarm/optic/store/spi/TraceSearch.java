package in.codefarm.optic.store.spi;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Searches traces.
 *
 * @param instances only traces with a request handled by one of these instances
 * @param from inclusive start of the window the trace must start in
 * @param to exclusive end of that window
 * @param route only traces in which one of these instances handled this route, or {@code null}
 * @param minDuration only traces at least this long, or {@code null}
 * @param errorsOnly only traces containing an error span
 * @param limit maximum number of results
 */
public record TraceSearch(
        InstanceFilter instances,
        Instant from,
        Instant to,
        @Nullable String route,
        @Nullable Duration minDuration,
        boolean errorsOnly,
        int limit) {

    /** Validates the search. */
    public TraceSearch {
        Objects.requireNonNull(instances, "instances");
        TimeWindows.requireOrdered(from, to);
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
    }
}

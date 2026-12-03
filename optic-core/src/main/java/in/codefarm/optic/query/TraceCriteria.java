package in.codefarm.optic.query;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Trace search filters.
 *
 * @param range traces must start in this range
 * @param scope instances to search
 * @param route only traces of this route, or {@code null}
 * @param minDuration only traces at least this long, or {@code null}
 * @param errorsOnly only traces with an error
 * @param limit maximum number of results
 */
public record TraceCriteria(
        TimeRange range,
        InstanceScope scope,
        @Nullable String route,
        @Nullable Duration minDuration,
        boolean errorsOnly,
        int limit) {}

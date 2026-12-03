package in.codefarm.optic.store.spi;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Selects business metric samples.
 *
 * @param instances instance filter
 * @param from inclusive start of the time window
 * @param to exclusive end of the time window
 * @param name one metric name, or {@code null} for all business metrics
 */
public record BusinessQuery(
        InstanceFilter instances,
        Instant from,
        Instant to,
        @Nullable String name) {

    /** Validates the query. */
    public BusinessQuery {
        Objects.requireNonNull(instances, "instances");
        TimeWindows.requireOrdered(from, to);
    }
}

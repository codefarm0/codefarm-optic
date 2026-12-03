package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.EndpointKey;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Selects HTTP buckets.
 *
 * @param instances instance filter
 * @param from inclusive start of the time window
 * @param to exclusive end of the time window
 * @param endpoint one endpoint, or {@code null} for all endpoints
 */
public record HttpQuery(
        InstanceFilter instances,
        Instant from,
        Instant to,
        @Nullable EndpointKey endpoint) {

    /** Validates the query. */
    public HttpQuery {
        Objects.requireNonNull(instances, "instances");
        TimeWindows.requireOrdered(from, to);
    }
}

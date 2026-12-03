package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.LogLevel;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Searches log records, newest first.
 *
 * @param instances instance filter
 * @param minLevel lowest level to include, or {@code null} for all levels
 * @param text case-insensitive text to find in the message or logger name, or {@code null}
 * @param traceId only records of this trace, or {@code null}
 * @param before only records strictly older than this cursor, or {@code null} for the newest
 * @param limit maximum number of records
 */
public record LogSearch(
        InstanceFilter instances,
        @Nullable LogLevel minLevel,
        @Nullable String text,
        @Nullable String traceId,
        @Nullable Instant before,
        int limit) {

    /** Validates the search. */
    public LogSearch {
        Objects.requireNonNull(instances, "instances");
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
    }
}

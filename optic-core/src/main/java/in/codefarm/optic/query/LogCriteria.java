package in.codefarm.optic.query;

import in.codefarm.optic.model.LogLevel;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Log search filters.
 *
 * @param scope instances to search
 * @param minLevel lowest level to include, or {@code null} for all
 * @param text case-insensitive text in message or logger, or {@code null}
 * @param traceId only lines of this trace, or {@code null}
 * @param before only lines older than this cursor, or {@code null} for the newest
 * @param limit page size
 */
public record LogCriteria(
        InstanceScope scope,
        @Nullable LogLevel minLevel,
        @Nullable String text,
        @Nullable String traceId,
        @Nullable Instant before,
        int limit) {}

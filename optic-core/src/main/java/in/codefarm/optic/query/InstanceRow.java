package in.codefarm.optic.query;

import java.time.Duration;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One application instance.
 *
 * @param key instance key used in filters
 * @param application application name
 * @param host host name
 * @param port server port, or {@code -1} if unknown
 * @param version application version, if known
 * @param startedAt JVM start time
 * @param lastHeartbeat last heartbeat
 * @param silence time since the last heartbeat
 * @param active whether it was heard from in the last minute
 * @param remote how it reports, or {@code null} for the instance Optic itself runs in
 */
public record InstanceRow(
        String key,
        String application,
        String host,
        int port,
        @Nullable String version,
        Instant startedAt,
        Instant lastHeartbeat,
        Duration silence,
        boolean active,
        @Nullable Remote remote) {

    public Duration uptime(Instant now) {
        return Duration.between(startedAt, now);
    }

    /**
     * An instance that sends its data here.
     *
     * @param opticVersion its Optic version, if known
     * @param resolution size of its HTTP buckets
     */
    public record Remote(@Nullable String opticVersion, Duration resolution) {}
}

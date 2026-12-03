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
 */
public record InstanceRow(
        String key,
        String application,
        String host,
        int port,
        @Nullable String version,
        Instant startedAt,
        Instant lastHeartbeat,
        Duration silence) {

    public Duration uptime(Instant now) {
        return Duration.between(startedAt, now);
    }
}

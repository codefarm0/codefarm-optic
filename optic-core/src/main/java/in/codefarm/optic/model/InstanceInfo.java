package in.codefarm.optic.model;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What is known about an instance besides its identity.
 *
 * @param id the instance
 * @param version application version, if known
 * @param lastHeartbeat last contact
 * @param remote how it reports, or {@code null} for the instance Optic itself runs in
 */
public record InstanceInfo(
        InstanceId id,
        @Nullable String version,
        Instant lastHeartbeat,
        @Nullable Remote remote) {

    public InstanceInfo {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(lastHeartbeat, "lastHeartbeat");
    }

    public InstanceInfo(InstanceId id, @Nullable String version, Instant lastHeartbeat) {
        this(id, version, lastHeartbeat, null);
    }

    /**
     * An instance that sends its data here.
     *
     * @param opticVersion its Optic version, if known
     * @param resolution size of its HTTP buckets
     */
    public record Remote(@Nullable String opticVersion, Duration resolution) {}
}

package in.codefarm.optic.model;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record InstanceInfo(InstanceId id, @Nullable String version, Instant lastHeartbeat) {

    public InstanceInfo {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(lastHeartbeat, "lastHeartbeat");
    }
}

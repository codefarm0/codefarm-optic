package in.codefarm.optic.model;

import java.time.Instant;
import java.util.Objects;

/** Identity of one running application instance; maps to an OpenTelemetry resource. */
public record InstanceId(String application, String host, int port, Instant startedAt) {

    public InstanceId {
        requireText(application, "application");
        requireText(host, "host");
        Objects.requireNonNull(startedAt, "startedAt");
    }

    public String key() {
        return application + "@" + host + ":" + port;
    }

    /** Whether both are the same application on the same host and port, possibly before and after a restart. */
    public boolean isSameAs(InstanceId other) {
        return key().equals(other.key());
    }

    /** This id or the other one, whichever started later. */
    public InstanceId latest(InstanceId other) {
        return other.startedAt.isAfter(startedAt) ? other : this;
    }

    public InstanceId withPort(int newPort) {
        return new InstanceId(application, host, newPort, startedAt);
    }

    private static void requireText(String value, String name) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}

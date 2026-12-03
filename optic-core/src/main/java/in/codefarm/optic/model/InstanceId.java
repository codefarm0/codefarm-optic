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

    public InstanceId withPort(int newPort) {
        return new InstanceId(application, host, newPort, startedAt);
    }

    private static void requireText(String value, String name) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}

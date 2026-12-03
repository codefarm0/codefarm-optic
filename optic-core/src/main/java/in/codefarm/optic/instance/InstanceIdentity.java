package in.codefarm.optic.instance;

import in.codefarm.optic.model.InstanceId;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

/** Identity of the local instance. The port is {@code -1} until the web server reports it. */
public final class InstanceIdentity {

    private static final String UNKNOWN_HOST = "unknown-host";

    private final AtomicReference<InstanceId> current;
    private final @Nullable String version;

    public InstanceIdentity(String application, @Nullable String version, Instant startedAt) {
        this(application, localHostName(), version, startedAt);
    }

    public InstanceIdentity(String application, String host, @Nullable String version, Instant startedAt) {
        this.current = new AtomicReference<>(new InstanceId(application, host, -1, startedAt));
        this.version = version;
    }

    public InstanceId current() {
        return current.get();
    }

    public @Nullable String version() {
        return version;
    }

    public void updatePort(int port) {
        current.updateAndGet(id -> id.withPort(port));
    }

    private static String localHostName() {
        try {
            String name = InetAddress.getLocalHost().getHostName();
            return name.isBlank() ? UNKNOWN_HOST : name;
        } catch (UnknownHostException | SecurityException e) {
            return UNKNOWN_HOST;
        }
    }
}

package in.codefarm.optic.instance;

import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.spi.InstanceRegistry;
import java.time.Clock;

/** Reports the local instance to the {@link InstanceRegistry}; called by the flusher on every flush. */
public final class InstanceHeartbeat {

    private final InstanceIdentity identity;
    private final InstanceRegistry registry;
    private final Clock clock;

    public InstanceHeartbeat(InstanceIdentity identity, InstanceRegistry registry, Clock clock) {
        this.identity = identity;
        this.registry = registry;
        this.clock = clock;
    }

    public void beat() {
        registry.heartbeat(new InstanceInfo(identity.current(), identity.version(), clock.instant()));
    }
}

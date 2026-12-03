package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.spi.InstanceRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory {@link InstanceRegistry}; in embedded mode it holds only the local instance. */
public final class InMemoryInstanceRegistry implements InstanceRegistry {

    private final Clock clock;
    private final Map<String, InstanceInfo> instances = new ConcurrentHashMap<>();

    public InMemoryInstanceRegistry(Clock clock) {
        this.clock = clock;
    }

    @Override
    public void heartbeat(InstanceInfo info) {
        instances.put(info.id().key(), info);
    }

    @Override
    public List<InstanceInfo> activeInstances(Duration maxSilence) {
        Instant threshold = clock.instant().minus(maxSilence);
        return instances.values().stream()
                .filter(info -> !info.lastHeartbeat().isBefore(threshold))
                .sorted(Comparator.comparing(info -> info.id().key()))
                .toList();
    }
}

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

/** In-memory {@link InstanceRegistry}. Forgets instances that have been silent for longer than the retention. */
public final class InMemoryInstanceRegistry implements InstanceRegistry {

    private final Clock clock;
    private final Duration retention;
    private final Map<String, InstanceInfo> instances = new ConcurrentHashMap<>();

    public InMemoryInstanceRegistry(Clock clock, Duration retention) {
        this.clock = clock;
        this.retention = retention;
    }

    @Override
    public void heartbeat(InstanceInfo info) {
        instances.put(info.id().key(), info);
        if (info.id().port() >= 0) {
            // Known by its port from now on; it had none until its web server was up.
            instances.computeIfPresent(
                    info.id().withPort(-1).key(),
                    (key, known) -> known.id().startedAt().equals(info.id().startedAt()) ? null : known);
        }
        Instant oldest = clock.instant().minus(retention);
        instances.values().removeIf(known -> known.lastHeartbeat().isBefore(oldest));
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

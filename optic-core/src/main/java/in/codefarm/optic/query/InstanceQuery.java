package in.codefarm.optic.query;

import in.codefarm.optic.store.spi.InstanceRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Active application instances, for the instances page and the instance selector. */
public final class InstanceQuery {

    private final InstanceRegistry registry;
    private final Clock clock;

    public InstanceQuery(InstanceRegistry registry, Clock clock) {
        this.registry = registry;
        this.clock = clock;
    }

    public List<InstanceRow> list() {
        Instant now = clock.instant();
        return registry.activeInstances(OverviewQuery.ACTIVE_INSTANCE_WINDOW).stream()
                .map(info -> new InstanceRow(
                        info.id().key(),
                        info.id().application(),
                        info.id().host(),
                        info.id().port(),
                        info.version(),
                        info.id().startedAt(),
                        info.lastHeartbeat(),
                        Duration.between(info.lastHeartbeat(), now)))
                .toList();
    }
}

package in.codefarm.optic.query;

import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.store.spi.InstanceRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** Active application instances, for the instances page and the instance selector. */
public final class InstanceQuery {

    /** Longer than any registry remembers an instance. */
    static final Duration KNOWN = Duration.ofDays(3650);

    private final InstanceRegistry registry;
    private final Clock clock;

    public InstanceQuery(InstanceRegistry registry, Clock clock) {
        this.registry = registry;
        this.clock = clock;
    }

    /** Instances heard from in the last minute. */
    public List<InstanceRow> list() {
        return rows(OverviewQuery.ACTIVE_INSTANCE_WINDOW);
    }

    /** All known instances, including ones that stopped reporting. */
    public List<InstanceRow> known() {
        return rows(KNOWN);
    }

    /** Names of all known applications, including ones that stopped but may still have stored data. */
    public List<String> services() {
        return registry.activeInstances(KNOWN).stream()
                .map(info -> info.id().application())
                .distinct()
                .sorted()
                .toList();
    }

    static boolean isActive(InstanceInfo info, Instant now) {
        return Duration.between(info.lastHeartbeat(), now).compareTo(OverviewQuery.ACTIVE_INSTANCE_WINDOW) <= 0;
    }

    private List<InstanceRow> rows(Duration maxSilence) {
        Instant now = clock.instant();
        return registry.activeInstances(maxSilence).stream()
                .map(info -> row(info, now))
                .toList();
    }

    private static InstanceRow row(InstanceInfo info, Instant now) {
        InstanceInfo.Remote remote = info.remote();
        return new InstanceRow(
                info.id().key(),
                info.id().application(),
                info.id().host(),
                info.id().port(),
                info.version(),
                info.id().startedAt(),
                info.lastHeartbeat(),
                Duration.between(info.lastHeartbeat(), now),
                isActive(info, now),
                remote == null ? null : new InstanceRow.Remote(remote.opticVersion(), remote.resolution()));
    }
}

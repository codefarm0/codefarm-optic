package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.InstanceInfo;
import java.time.Duration;
import java.util.List;

/** Tracks running application instances through heartbeats. */
public interface InstanceRegistry {

    /**
     * Records that an instance is alive.
     *
     * @param info instance identity, version and heartbeat time
     */
    void heartbeat(InstanceInfo info);

    /**
     * Lists instances that sent a heartbeat recently.
     *
     * @param maxSilence how long an instance may stay silent and still count as active
     * @return active instances
     */
    List<InstanceInfo> activeInstances(Duration maxSilence);
}

package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.InstanceId;
import java.time.Instant;

/** Extra work run on the flusher thread after buffered signals are written, e.g. business meter sampling. */
@FunctionalInterface
public interface FlushHook {

    /**
     * Runs once per flush.
     *
     * @param now flush time
     * @param instance current local instance
     */
    void onFlush(Instant now, InstanceId instance);
}

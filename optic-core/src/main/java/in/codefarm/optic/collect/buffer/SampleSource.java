package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.InstanceId;
import java.time.Instant;
import java.util.List;

/** Business samples taken on the flusher thread, once for each batch. */
@FunctionalInterface
public interface SampleSource {

    /**
     * Samples everything that changed since the previous call.
     *
     * @param now flush time
     * @param instance current local instance
     */
    List<BusinessSample> sample(Instant now, InstanceId instance);
}

package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.InstanceId;
import org.jspecify.annotations.Nullable;

/**
 * Restricts a query to one instance, or none.
 *
 * @param instanceKey {@link InstanceId#key()} of the instance, or {@code null} for all instances
 */
public record InstanceFilter(@Nullable String instanceKey) {

    /**
     * Matches every instance.
     *
     * @return a filter without restriction
     */
    public static InstanceFilter all() {
        return new InstanceFilter(null);
    }

    /**
     * Tests an instance against this filter.
     *
     * @param instance instance to test
     * @return whether the instance matches
     */
    public boolean matches(InstanceId instance) {
        return matchesKey(instance.key());
    }

    /**
     * Tests an instance key against this filter.
     *
     * @param key {@link InstanceId#key()} to test
     * @return whether the key matches
     */
    public boolean matchesKey(String key) {
        return instanceKey == null || instanceKey.equals(key);
    }
}

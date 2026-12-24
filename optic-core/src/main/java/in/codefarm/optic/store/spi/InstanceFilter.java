package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.InstanceId;
import org.jspecify.annotations.Nullable;

/**
 * Restricts a query to one application, one instance, or neither.
 *
 * @param application {@link InstanceId#application()} to match, or {@code null} for all applications
 * @param instanceKey {@link InstanceId#key()} of the instance, or {@code null} for all instances
 */
public record InstanceFilter(
        @Nullable String application, @Nullable String instanceKey) {

    /**
     * Matches every instance.
     *
     * @return a filter without restriction
     */
    public static InstanceFilter all() {
        return new InstanceFilter(null, null);
    }

    /**
     * Tests an instance against this filter.
     *
     * @param instance instance to test
     * @return whether the instance matches
     */
    public boolean matches(InstanceId instance) {
        return matches(instance.application(), instance.key());
    }

    /**
     * Tests an instance by its application and key.
     *
     * @param instanceApplication {@link InstanceId#application()} to test
     * @param key {@link InstanceId#key()} to test
     * @return whether the instance matches
     */
    public boolean matches(String instanceApplication, String key) {
        return (application == null || application.equals(instanceApplication))
                && (instanceKey == null || instanceKey.equals(key));
    }
}

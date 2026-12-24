package in.codefarm.optic.query;

import in.codefarm.optic.store.spi.InstanceFilter;
import org.jspecify.annotations.Nullable;

/**
 * Which instances a query covers. The query layer's own type, so UIs never depend on the store SPI (LLD §3.1).
 *
 * @param service one application name, or {@code null} for all applications
 * @param instanceKey one instance key, or {@code null} for all instances
 */
public record InstanceScope(
        @Nullable String service, @Nullable String instanceKey) {

    public static InstanceScope all() {
        return new InstanceScope(null, null);
    }

    public static InstanceScope ofService(String service) {
        return new InstanceScope(service, null);
    }

    InstanceFilter toFilter() {
        return new InstanceFilter(service, instanceKey);
    }
}

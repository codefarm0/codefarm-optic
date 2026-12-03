package in.codefarm.optic.query;

import in.codefarm.optic.store.spi.InstanceFilter;
import org.jspecify.annotations.Nullable;

/**
 * Which instances a query covers. The query layer's own type, so UIs never depend on the store SPI (LLD §3.1).
 *
 * @param instanceKey one instance key, or {@code null} for all instances
 */
public record InstanceScope(@Nullable String instanceKey) {

    public static InstanceScope all() {
        return new InstanceScope(null);
    }

    InstanceFilter toFilter() {
        return new InstanceFilter(instanceKey);
    }
}

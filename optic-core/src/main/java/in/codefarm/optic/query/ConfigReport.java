package in.codefarm.optic.query;

import java.util.List;

/**
 * Read-only view of Optic's effective configuration and detected features (LLD §10.1 {@code /optic/config}).
 *
 * @param features feature status in display order
 * @param properties effective {@code optic.*} settings
 */
public record ConfigReport(List<FeatureStatus> features, List<ConfigEntry> properties) {

    public ConfigReport {
        features = List.copyOf(features);
        properties = List.copyOf(properties);
    }
}

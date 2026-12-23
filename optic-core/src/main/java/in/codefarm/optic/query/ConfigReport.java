package in.codefarm.optic.query;

import java.util.List;

/**
 * Read-only view of Optic's effective configuration and detected features (LLD §10.1 {@code /optic/config}).
 *
 * @param features feature status in display order
 * @param properties effective {@code optic.*} settings
 * @param skippedComponents components that request paths don't show, by class name
 */
public record ConfigReport(
        List<FeatureStatus> features, List<ConfigEntry> properties, List<SkippedComponent> skippedComponents) {

    public ConfigReport {
        features = List.copyOf(features);
        properties = List.copyOf(properties);
        skippedComponents = List.copyOf(skippedComponents);
    }
}

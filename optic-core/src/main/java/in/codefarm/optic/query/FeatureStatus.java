package in.codefarm.optic.query;

/**
 * Whether one Optic feature is running, and why not if it is not.
 *
 * @param name feature name, e.g. {@code traces}
 * @param active whether the feature is collecting data
 * @param detail what is active, or the reason it is skipped
 */
public record FeatureStatus(String name, boolean active, String detail) {}

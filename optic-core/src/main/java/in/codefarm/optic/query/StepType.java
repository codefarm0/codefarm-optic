package in.codefarm.optic.query;

import in.codefarm.optic.model.SpanRecord;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** What a step of the request path is, with the label shown to the user. */
public enum StepType {
    SERVER("http server"),
    CONTROLLER("controller"),
    SERVICE("service"),
    REPOSITORY("repository"),
    COMPONENT("component"),
    /** A span the application creates itself, for example with {@code @Observed}. */
    OBSERVED("observed"),
    CLIENT("network call"),
    PRODUCER("message sent"),
    CONSUMER("message received");

    private static final Map<String, StepType> COMPONENTS =
            Map.of("controller", CONTROLLER, "service", SERVICE, "repository", REPOSITORY, "component", COMPONENT);

    private final String label;

    StepType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isApplicationComponent() {
        return COMPONENTS.containsValue(this);
    }

    static StepType of(SpanRecord span) {
        @Nullable String component = span.attributes().get(SpanRecord.COMPONENT_ATTRIBUTE);
        if (component != null) {
            return COMPONENTS.getOrDefault(component, COMPONENT);
        }
        return switch (span.kind()) {
            case SERVER -> SERVER;
            case CLIENT -> CLIENT;
            case PRODUCER -> PRODUCER;
            case CONSUMER -> CONSUMER;
            case INTERNAL -> OBSERVED;
        };
    }
}

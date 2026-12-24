package in.codefarm.optic.query;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Which services of a {@link FlowDiagram} show their steps.
 *
 * @param choice how the open services are chosen
 * @param ids {@link ServiceVisit#id()} of the open services; only used with {@link Choice#SELECTED}
 */
public record OpenServices(Choice choice, Set<String> ids) {

    private static final String ALL = "all";
    private static final String NONE = "none";

    /** How the open services are chosen. */
    public enum Choice {
        /** All if they fit, otherwise the one that failed or took the most time. */
        AUTOMATIC,
        ALL,
        SELECTED
    }

    public OpenServices {
        ids = Set.copyOf(ids);
    }

    public static OpenServices automatic() {
        return new OpenServices(Choice.AUTOMATIC, Set.of());
    }

    public static OpenServices all() {
        return new OpenServices(Choice.ALL, Set.of());
    }

    public static OpenServices only(Set<String> ids) {
        return new OpenServices(Choice.SELECTED, ids);
    }

    /** Reads the value of a URL parameter; blank means automatic. */
    public static OpenServices parse(String value) {
        return switch (value) {
            case "" -> automatic();
            case ALL -> all();
            case NONE -> only(Set.of());
            default ->
                only(Arrays.stream(value.split(",")).filter(id -> !id.isBlank()).collect(Collectors.toSet()));
        };
    }

    /** The value {@link #parse} reads, for links. */
    public String toParameter() {
        return switch (choice) {
            case AUTOMATIC -> "";
            case ALL -> ALL;
            case SELECTED -> ids.isEmpty() ? NONE : ids.stream().sorted().collect(Collectors.joining(","));
        };
    }

    /** These services plus the given one, or without it if it is open. */
    OpenServices toggled(String id) {
        Set<String> changed = new LinkedHashSet<>(ids);
        if (!changed.remove(id)) {
            changed.add(id);
        }
        return only(changed);
    }
}

package in.codefarm.optic.query;

/** What is selected on the service map. */
public sealed interface ServiceMapSelection {

    /** Nothing is selected. */
    record None() implements ServiceMapSelection {}

    /** A service and with it its connections. */
    record Service(String name) implements ServiceMapSelection {}

    /** The calls from one service to another. */
    record Connection(String caller, String called) implements ServiceMapSelection {}

    static ServiceMapSelection none() {
        return new None();
    }

    default boolean isEmpty() {
        return this instanceof None;
    }

    default boolean isService(String name) {
        return this instanceof Service(String selected) && selected.equals(name);
    }

    default boolean isConnection(ServiceConnection connection) {
        return this instanceof Connection(String caller, String called) && connection.isBetween(caller, called);
    }

    /** Whether the connection is selected or belongs to the selected service. */
    default boolean highlights(ServiceConnection connection) {
        return switch (this) {
            case None none -> false;
            case Service(String name) -> connection.touches(name);
            case Connection(String caller, String called) -> connection.isBetween(caller, called);
        };
    }
}

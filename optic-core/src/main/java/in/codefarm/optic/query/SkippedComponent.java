package in.codefarm.optic.query;

/**
 * An application component that request paths don't show.
 *
 * @param className fully qualified class name
 * @param reason why Optic does not trace it
 */
public record SkippedComponent(String className, String reason) {}

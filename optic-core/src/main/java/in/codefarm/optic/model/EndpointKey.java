package in.codefarm.optic.model;

/**
 * An HTTP endpoint identified by method and route template (e.g. {@code /api/orders/{id}}), never a raw URI.
 */
public record EndpointKey(String method, String route) {

    public static final String UNMAPPED_ROUTE = "UNMAPPED";

    public EndpointKey {
        if (method.isBlank() || route.isBlank()) {
            throw new IllegalArgumentException("method and route must not be blank");
        }
    }

    public String label() {
        return method + " " + route;
    }
}

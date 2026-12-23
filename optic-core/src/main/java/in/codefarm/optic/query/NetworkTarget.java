package in.codefarm.optic.query;

import in.codefarm.optic.model.SpanKind;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Which service a network call went to (LLD §19.7). */
final class NetworkTarget {

    // client.name is what Spring's HTTP clients report, server.address the OpenTelemetry convention.
    private static final List<String> HOST_ATTRIBUTES = List.of("client.name", "server.address");
    private static final String NO_VALUE = "none";

    private NetworkTarget() {}

    /** The host, else the span name; {@code null} when the span is not a network call. */
    static @Nullable String of(SpanKind kind, String name, Map<String, String> attributes) {
        if (kind != SpanKind.CLIENT) {
            return null;
        }
        for (String key : HOST_ATTRIBUTES) {
            String host = attributes.get(key);
            if (host != null && !host.isBlank() && !host.equalsIgnoreCase(NO_VALUE)) {
                return host;
            }
        }
        return name;
    }
}

package in.codefarm.optic.autoconfigure.http;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import java.util.List;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Disables observations for requests to Optic's own UI (and, optionally, actuator), so browsing Optic neither shows up
 * in its metrics nor creates traces (LLD §8.2).
 */
public final class OpticObservationPredicate implements ObservationPredicate {

    private final List<String> excludedPrefixes;

    public OpticObservationPredicate(List<String> excludedPathPrefixes) {
        this.excludedPrefixes = List.copyOf(excludedPathPrefixes);
    }

    @Override
    public boolean test(String name, Observation.Context context) {
        if (!(context instanceof ServerRequestObservationContext server)) {
            return true;
        }
        String path = applicationPath(server);
        for (String prefix : excludedPrefixes) {
            if (path.equals(prefix) || path.startsWith(prefix + "/")) {
                return false;
            }
        }
        return true;
    }

    private static String applicationPath(ServerRequestObservationContext context) {
        String uri = context.getCarrier().getRequestURI();
        String contextPath = context.getCarrier().getContextPath();
        return contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
    }
}

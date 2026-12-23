package in.codefarm.optic.query;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The components and network calls a request went through (LLD §19.7).
 *
 * @param roots steps without a stored caller; normally only the HTTP request
 * @param steps every step in call order
 * @param headline what to say first about this request
 * @param statusCode HTTP status of the response, if known
 * @param duration duration of the whole trace
 * @param waiting time covered by network calls, parallel calls counted once
 * @param droppedCalls calls left out because of the per-trace limit
 */
public record RequestPath(
        List<PathStep> roots,
        List<PathStep> steps,
        PathHeadline headline,
        @Nullable String statusCode,
        Duration duration,
        Duration waiting,
        long droppedCalls) {

    public RequestPath {
        roots = List.copyOf(roots);
        steps = List.copyOf(steps);
    }

    /** Time not spent waiting for other services. */
    public Duration inside() {
        return duration.minus(waiting);
    }

    public String application() {
        return roots.getFirst().application();
    }

    /** Whether the trace holds spans of more than one application, which needs a shared store. */
    public boolean spansServices() {
        return steps.stream().map(PathStep::application).distinct().count() > 1;
    }

    public boolean hasNetworkCalls() {
        return steps.stream().anyMatch(PathStep::isNetworkCall);
    }

    public Optional<PathStep> stepOf(String spanId) {
        return steps.stream().filter(step -> step.covers(spanId)).findFirst();
    }

    /**
     * The path as a diagram.
     *
     * @param all whether to draw every step of a large request
     */
    public FlowDiagram flow(boolean all) {
        return new FlowLayout(this, all).diagram();
    }
}

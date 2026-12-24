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
 * @param visits every service the request went through, in call order
 * @param headline what to say first about this request
 * @param statusCode HTTP status of the response, if known
 * @param duration duration of the whole trace
 * @param waiting time covered by network calls of the service that received the request, parallel calls counted once
 * @param droppedCalls calls left out because of the per-trace limit
 */
public record RequestPath(
        List<PathStep> roots,
        List<PathStep> steps,
        List<ServiceVisit> visits,
        PathHeadline headline,
        @Nullable String statusCode,
        Duration duration,
        Duration waiting,
        long droppedCalls) {

    public RequestPath {
        roots = List.copyOf(roots);
        steps = List.copyOf(steps);
        visits = List.copyOf(visits);
    }

    /** Time not spent waiting for other services. */
    public Duration inside() {
        return duration.minus(waiting);
    }

    public String application() {
        return roots.getFirst().application();
    }

    /** Whether the trace holds spans of more than one application, which needs services that send here. */
    public boolean spansServices() {
        return steps.stream().map(PathStep::application).distinct().count() > 1;
    }

    public boolean hasNetworkCalls() {
        return steps.stream().anyMatch(PathStep::isNetworkCall);
    }

    public Optional<PathStep> stepOf(String spanId) {
        return steps.stream().filter(step -> step.covers(spanId)).findFirst();
    }

    /** The service whose request, or first step, has this span. */
    public Optional<ServiceVisit> visitOf(String spanId) {
        return visits.stream().filter(visit -> visit.entry().covers(spanId)).findFirst();
    }

    /** The service in which the step ran. */
    public ServiceVisit visitOf(PathStep step) {
        return visits.stream().filter(visit -> visit.holds(step)).findFirst().orElse(visits.getFirst());
    }

    /** The services a network call reached; empty if none of them reported anything. */
    public List<ServiceVisit> visitsBy(PathStep call) {
        return visits.stream().filter(visit -> call.equals(visit.call())).toList();
    }

    /** What to call the other end of a network call: the service, or the host if it reported nothing. */
    public String calledName(PathStep call) {
        String host = call.target() == null ? call.name() : call.target();
        return visitsBy(call).stream().findFirst().map(ServiceVisit::name).orElse(host);
    }

    /** The step that called the given one, if known. */
    public Optional<PathStep> callerOf(PathStep step) {
        return steps.stream()
                .filter(caller -> caller.children().stream().anyMatch(callee -> callee.index() == step.index()))
                .findFirst();
    }

    /** The service the headline is about: where the request failed or took the most time. */
    public ServiceVisit mainVisit() {
        return visitOf(headline.step());
    }

    /** The path as a diagram. */
    public FlowDiagram flow(FlowOptions options) {
        return FlowLayout.diagram(this, options);
    }
}

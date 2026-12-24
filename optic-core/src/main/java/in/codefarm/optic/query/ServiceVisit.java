package in.codefarm.optic.query;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * One service a request went through. A service that is called twice is visited twice.
 *
 * @param entry the request it handled; another step if the service reported no HTTP request
 * @param call the network call that reached it; {@code null} for the first service
 * @param caller the step that made the call, if known
 * @param inside time not spent waiting for network calls
 * @param steps its own steps in call order, without the HTTP request and network calls
 * @param calls its network calls in call order
 */
public record ServiceVisit(
        PathStep entry,
        @Nullable PathStep call,
        @Nullable PathStep caller,
        Duration inside,
        List<PathStep> steps,
        List<PathStep> calls) {

    public ServiceVisit {
        steps = List.copyOf(steps);
        calls = List.copyOf(calls);
    }

    /** Identifies this visit within the trace. */
    public String id() {
        return entry.spanId();
    }

    public String name() {
        return entry.application();
    }

    public Duration waiting() {
        return entry.duration().minus(inside);
    }

    /** Time the call took outside this service: network and connection. */
    public Duration onTheWay() {
        if (call == null || call.duration().compareTo(entry.duration()) < 0) {
            return Duration.ZERO;
        }
        return call.duration().minus(entry.duration());
    }

    /** Number of different classes seen in this service. */
    public long classes() {
        return steps.stream().map(PathStep::title).distinct().count();
    }

    /** The steps with the most own time, slowest first. */
    public List<PathStep> slowest(int limit) {
        return steps.stream()
                .sorted(Comparator.comparing(PathStep::ownTime).reversed())
                .limit(limit)
                .toList();
    }

    /** The step in which the failure of this service started. */
    public Optional<PathStep> failedStep() {
        return steps.stream()
                .filter(step -> step.failure() != null && step.failure().origin())
                .findFirst();
    }

    /** Whether the step ran in this service. */
    public boolean holds(PathStep step) {
        return entry.equals(step) || steps.contains(step) || calls.contains(step);
    }
}

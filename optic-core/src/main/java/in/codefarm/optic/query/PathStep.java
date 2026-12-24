package in.codefarm.optic.query;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One step of a request path: a call, or several calls of the same method by the same caller shown as one.
 *
 * @param index position in call order, 0 for the first step
 * @param depth number of steps above this one
 * @param spanIds spans of this step, first call first
 * @param name span name
 * @param type what the step is
 * @param application application that ran the step
 * @param instanceKey instance that ran the step
 * @param statusCode HTTP status, if known
 * @param target called host for network calls
 * @param method fully qualified method, if known
 * @param calledBy name of the calling step, if any
 * @param duration time of all calls together
 * @param ownTime {@code duration} without the time covered by the steps below
 * @param slowest duration of the slowest call
 * @param failure exception of a failed step
 * @param children steps called by this one, in start order
 */
public record PathStep(
        int index,
        int depth,
        List<String> spanIds,
        String name,
        StepType type,
        String application,
        String instanceKey,
        @Nullable String statusCode,
        @Nullable String target,
        @Nullable String method,
        @Nullable String calledBy,
        Duration duration,
        Duration ownTime,
        Duration slowest,
        @Nullable StepFailure failure,
        List<PathStep> children) {

    public PathStep {
        spanIds = List.copyOf(spanIds);
        children = List.copyOf(children);
    }

    /** The span shown when the step is selected. */
    public String spanId() {
        return spanIds.getFirst();
    }

    /** Whether the span is one of the calls of this step. */
    public boolean covers(String spanId) {
        return spanIds.contains(spanId);
    }

    public int calls() {
        return spanIds.size();
    }

    public boolean isRepeated() {
        return calls() > 1;
    }

    public Duration average() {
        return duration.dividedBy(calls());
    }

    public boolean isNetworkCall() {
        return type == StepType.CLIENT;
    }

    public boolean isFailed() {
        return failure != null;
    }

    /** The class name of a component step, otherwise the whole name. */
    public String title() {
        int separator = separator();
        return separator < 0 ? name : name.substring(0, separator);
    }

    /** The method name of a component step, otherwise what the step is. */
    public String subtitle() {
        int separator = separator();
        return separator < 0 ? type.label() : name.substring(separator + 1);
    }

    private int separator() {
        return type.isApplicationComponent() ? name.lastIndexOf('.') : -1;
    }
}

package in.codefarm.optic.query;

import in.codefarm.optic.model.NetworkTarget;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.spi.TraceDetail;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Turns the spans of one trace into a {@link RequestPath}. Not reusable. */
final class RequestPathBuilder {

    // Written by ComponentSpanInterceptor; collect and query must not depend on each other.
    private static final String DROPPED_ATTRIBUTE = "optic.components.dropped";
    private static final String FUNCTION_ATTRIBUTE = "code.function.name";
    private static final List<String> STATUS_ATTRIBUTES =
            List.of("http.response.status_code", "http.status_code", "status");

    private final TraceDetail detail;
    private final SpanTree tree;
    private int nextIndex;

    private RequestPathBuilder(TraceDetail detail) {
        this.detail = detail;
        this.tree = SpanTree.of(detail.spans());
    }

    static RequestPath build(TraceDetail detail) {
        return new RequestPathBuilder(detail).build();
    }

    private RequestPath build() {
        List<PathStep> roots =
                tree.roots().stream().map(root -> step(List.of(root), null, 0)).toList();
        List<PathStep> steps = new ArrayList<>();
        roots.forEach(root -> collect(root, steps));
        Instant start = detail.summary().start();
        Duration duration = detail.summary().duration();
        String application = tree.roots().getFirst().instance().application();
        List<SpanRecord> calls = detail.spans().stream()
                .filter(span -> StepType.of(span) == StepType.CLIENT)
                .filter(span -> span.instance().application().equals(application))
                .toList();
        return new RequestPath(
                roots,
                steps,
                visits(roots, steps),
                headline(roots.getFirst(), steps),
                statusCode(tree.roots().getFirst()),
                duration,
                covered(start, start.plus(duration), calls),
                detail.spans().stream()
                        .mapToLong(RequestPathBuilder::droppedCalls)
                        .sum());
    }

    private PathStep step(List<SpanRecord> calls, @Nullable SpanRecord parent, int depth) {
        int index = nextIndex++;
        SpanRecord first = calls.getFirst();
        List<SpanRecord> below = calls.stream()
                .flatMap(call -> tree.childrenOf(call).stream())
                .sorted(SpanTree.BY_START)
                .toList();
        List<PathStep> children = groupRepeats(below).stream()
                .map(group -> step(group, first, depth + 1))
                .toList();
        return new PathStep(
                index,
                depth,
                calls.stream().map(SpanRecord::spanId).toList(),
                first.name(),
                StepType.of(first),
                first.instance().application(),
                first.instance().key(),
                statusCode(first),
                NetworkTarget.of(first.kind(), first.name(), first.attributes()),
                method(first),
                parent == null ? null : parent.name(),
                sum(calls.stream().map(SpanRecord::duration).toList()),
                sum(calls.stream().map(this::ownTime).toList()),
                calls.stream()
                        .map(SpanRecord::duration)
                        .max(Comparator.naturalOrder())
                        .orElseThrow(),
                failure(first, below, parent),
                children);
    }

    /** Failed calls stay on their own, so every error remains visible. */
    private static Collection<List<SpanRecord>> groupRepeats(List<SpanRecord> siblings) {
        record Repeat(
                String name,
                StepType type,
                String application,
                @Nullable String target) {}
        Map<Object, List<SpanRecord>> groups = new LinkedHashMap<>();
        for (SpanRecord span : siblings) {
            Object key = span.isError()
                    ? span.spanId()
                    : new Repeat(
                            span.name(),
                            StepType.of(span),
                            span.instance().application(),
                            NetworkTarget.of(span.kind(), span.name(), span.attributes()));
            groups.computeIfAbsent(key, any -> new ArrayList<>()).add(span);
        }
        return groups.values();
    }

    private static @Nullable StepFailure failure(SpanRecord span, List<SpanRecord> below, @Nullable SpanRecord parent) {
        if (!span.isError()) {
            return null;
        }
        return new StepFailure(
                span.errorType(),
                span.errorMessage(),
                below.stream().noneMatch(SpanRecord::isError),
                parent != null && !parent.isError());
    }

    private Duration ownTime(SpanRecord span) {
        return span.duration().minus(covered(span.start(), span.end(), tree.childrenOf(span)));
    }

    /** Time between {@code from} and {@code to} covered by the spans, overlaps counted once. */
    private static Duration covered(Instant from, Instant to, List<SpanRecord> spans) {
        Duration covered = Duration.ZERO;
        Instant reached = from;
        for (SpanRecord span : spans.stream().sorted(SpanTree.BY_START).toList()) {
            Instant start = span.start().isAfter(reached) ? span.start() : reached;
            Instant end = span.end().isBefore(to) ? span.end() : to;
            if (end.isAfter(start)) {
                covered = covered.plus(Duration.between(start, end));
                reached = end;
            }
        }
        return covered;
    }

    private static PathHeadline headline(PathStep root, List<PathStep> steps) {
        if (root.isFailed()) {
            PathStep origin = origin(root);
            var kind = origin.isNetworkCall() ? PathHeadline.Kind.FAILED_CALL : PathHeadline.Kind.FAILED;
            return new PathHeadline(kind, origin, callerOf(origin, steps));
        }
        for (PathStep step : steps) {
            StepFailure failure = step.failure();
            if (failure != null && failure.handled()) {
                PathStep caller = callerOf(step, steps);
                var kind = caller != null && caller.type() == StepType.SERVER
                        ? PathHeadline.Kind.ANSWERED
                        : PathHeadline.Kind.HANDLED;
                return new PathHeadline(kind, step, caller);
            }
        }
        PathStep slowest =
                steps.stream().max(Comparator.comparing(PathStep::ownTime)).orElseThrow();
        var kind = slowest.isRepeated()
                ? PathHeadline.Kind.REPEATED
                : slowest.isNetworkCall() ? PathHeadline.Kind.WAITED : PathHeadline.Kind.SLOWEST;
        return new PathHeadline(kind, slowest, callerOf(slowest, steps));
    }

    /** Follows the last failed step down: earlier ones, such as a retried call, did not end the request. */
    private static PathStep origin(PathStep failed) {
        return failed.children().stream()
                .filter(PathStep::isFailed)
                .reduce((earlier, later) -> later)
                .map(RequestPathBuilder::origin)
                .orElse(failed);
    }

    private static @Nullable PathStep callerOf(PathStep step, List<PathStep> steps) {
        return steps.stream()
                .filter(candidate -> candidate.children().contains(step))
                .findFirst()
                .orElse(null);
    }

    private List<ServiceVisit> visits(List<PathStep> roots, List<PathStep> steps) {
        Map<String, SpanRecord> spans = new HashMap<>();
        detail.spans().forEach(span -> spans.put(span.spanId(), span));
        List<ServiceVisit> visits = new ArrayList<>();
        roots.forEach(root -> visit(root, null, steps, spans, visits));
        return visits;
    }

    private void visit(
            PathStep entry,
            @Nullable PathStep call,
            List<PathStep> steps,
            Map<String, SpanRecord> spans,
            List<ServiceVisit> visits) {
        List<PathStep> own = new ArrayList<>();
        List<PathStep> calls = new ArrayList<>();
        if (entry.type() == StepType.SERVER) {
            entry.children().forEach(child -> collectOwn(child, own, calls));
        } else {
            collectOwn(entry, own, calls);
        }
        Duration inside = sum(entry.spanIds().stream()
                .map(spans::get)
                .map(span -> span.duration().minus(covered(span.start(), span.end(), networkCalls(span))))
                .toList());
        PathStep caller = call == null ? null : callerOf(call, steps);
        visits.add(new ServiceVisit(entry, call, caller, inside, own, calls));
        for (PathStep outgoing : calls) {
            outgoing.children().stream()
                    .filter(child -> child.type() == StepType.SERVER)
                    .forEach(child -> visit(child, outgoing, steps, spans, visits));
        }
    }

    private static void collectOwn(PathStep step, List<PathStep> own, List<PathStep> calls) {
        (step.isNetworkCall() ? calls : own).add(step);
        step.children().stream()
                .filter(child -> !step.isNetworkCall() || child.type() != StepType.SERVER)
                .forEach(child -> collectOwn(child, own, calls));
    }

    /** The outermost network calls at or below a span. */
    private List<SpanRecord> networkCalls(SpanRecord span) {
        if (StepType.of(span) == StepType.CLIENT) {
            return List.of(span);
        }
        return tree.childrenOf(span).stream()
                .flatMap(child -> networkCalls(child).stream())
                .toList();
    }

    private static void collect(PathStep step, List<PathStep> steps) {
        steps.add(step);
        step.children().forEach(child -> collect(child, steps));
    }

    private static @Nullable String method(SpanRecord span) {
        Map<String, String> attributes = span.attributes();
        String function = attributes.get(FUNCTION_ATTRIBUTE);
        if (function != null) {
            return function;
        }
        // Set by Micrometer's ObservedAspect.
        String type = attributes.get("class");
        String method = attributes.get("method");
        return type == null || method == null ? null : type + "." + method;
    }

    private static @Nullable String statusCode(SpanRecord span) {
        return STATUS_ATTRIBUTES.stream()
                .map(span.attributes()::get)
                .filter(Objects::nonNull)
                .filter(status -> status.length() == 3 && status.chars().allMatch(Character::isDigit))
                .findFirst()
                .orElse(null);
    }

    private static long droppedCalls(SpanRecord span) {
        String dropped = span.attributes().get(DROPPED_ATTRIBUTE);
        try {
            return dropped == null ? 0 : Long.parseLong(dropped);
        } catch (NumberFormatException e) {
            // Spans can come from other instrumentation or be redacted; a wrong value is no reason to fail the page.
            return 0;
        }
    }

    private static Duration sum(List<Duration> durations) {
        return durations.stream().reduce(Duration.ZERO, Duration::plus);
    }
}

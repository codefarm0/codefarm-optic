package in.codefarm.optic.store.memory;

import in.codefarm.optic.model.NetworkTarget;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * Brings the two ends of a network call together: services report at different times, in either order. Both sides are
 * bounded; the oldest entry leaves early when one is full. Not thread-safe.
 */
final class PendingCalls {

    private final Duration patience;
    private final int maxPending;
    private final Map<CallId, Waiting> clients = new LinkedHashMap<>();
    private final Map<CallId, Answer> servers = new LinkedHashMap<>();

    PendingCalls(Duration patience, int maxPending) {
        this.patience = patience;
        this.maxPending = maxPending;
    }

    /** Returns the calls that are settled now: answered, or given up because no answer came in time. */
    List<Call> add(List<SpanRecord> spans, Instant now) {
        List<Call> settled = new ArrayList<>();
        for (SpanRecord span : spans) {
            Call answered = switch (span.kind()) {
                case CLIENT -> addClient(span, now);
                case SERVER -> addServer(span, now);
                default -> null;
            };
            if (answered != null) {
                settled.add(answered);
            }
        }
        Instant deadline = now.minus(patience);
        removeOldest(clients, waiting -> !waiting.since.isAfter(deadline))
                .forEach(waiting -> settled.add(waiting.call));
        removeOldest(servers, answer -> !answer.since.isAfter(deadline));
        return settled;
    }

    private @Nullable Call addClient(SpanRecord span, Instant now) {
        String host = NetworkTarget.of(SpanKind.CLIENT, span.name(), span.attributes());
        var call = new Call(
                span.traceId(),
                span.instance().application(),
                host == null ? span.name() : host,
                null,
                span.end(),
                span.duration(),
                span.isError());
        var id = new CallId(span.traceId(), span.spanId());
        Answer answer = servers.remove(id);
        if (answer != null) {
            return call.answeredBy(answer.application);
        }
        clients.put(id, new Waiting(call, now));
        return null;
    }

    private @Nullable Call addServer(SpanRecord span, Instant now) {
        if (span.parentSpanId() == null) {
            return null;
        }
        var id = new CallId(span.traceId(), span.parentSpanId());
        String application = span.instance().application();
        Waiting waiting = clients.remove(id);
        if (waiting != null) {
            return waiting.call.answeredBy(application);
        }
        servers.put(id, new Answer(application, now));
        return null;
    }

    private <T> List<T> removeOldest(Map<CallId, T> pending, Predicate<T> expired) {
        List<T> removed = new ArrayList<>();
        Iterator<T> oldestFirst = pending.values().iterator();
        while (oldestFirst.hasNext()) {
            T entry = oldestFirst.next();
            if (pending.size() <= maxPending && !expired.test(entry)) {
                break;
            }
            oldestFirst.remove();
            removed.add(entry);
        }
        return removed;
    }

    /**
     * A finished network call.
     *
     * @param host where the caller sent it
     * @param answeredBy application that handled it, or {@code null} if none reported it
     */
    record Call(
            String traceId,
            String caller,
            String host,
            @Nullable String answeredBy,
            Instant end,
            Duration duration,
            boolean error) {

        private Call answeredBy(String application) {
            return new Call(traceId, caller, host, application, end, duration, error);
        }
    }

    /** The span both ends know: the caller's. */
    private record CallId(String traceId, String spanId) {}

    private record Waiting(Call call, Instant since) {}

    private record Answer(String application, Instant since) {}
}

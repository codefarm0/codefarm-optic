package in.codefarm.optic.collect.buffer;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded queues between collectors and the flusher. {@link #offer(Signal)} never blocks: when a queue is full the
 * signal is dropped and counted (LLD §8.1).
 */
public final class SignalBuffer {

    private final ArrayBlockingQueue<HttpSignal> http;
    private final ArrayBlockingQueue<SpanSignal> spans;
    private final ArrayBlockingQueue<LogSignal> logs;
    private final Map<SignalType, LongAdder> dropped = new EnumMap<>(SignalType.class);

    public SignalBuffer(int httpCapacity, int spanCapacity, int logCapacity) {
        this.http = new ArrayBlockingQueue<>(httpCapacity);
        this.spans = new ArrayBlockingQueue<>(spanCapacity);
        this.logs = new ArrayBlockingQueue<>(logCapacity);
        for (SignalType type : SignalType.values()) {
            dropped.put(type, new LongAdder());
        }
    }

    /** Adds a signal; returns {@code false} if it was dropped because the queue is full. */
    public boolean offer(Signal signal) {
        boolean accepted = switch (signal) {
            case HttpSignal s -> http.offer(s);
            case SpanSignal s -> spans.offer(s);
            case LogSignal s -> logs.offer(s);
        };
        if (!accepted) {
            dropped.get(typeOf(signal)).increment();
        }
        return accepted;
    }

    public int drainHttp(Collection<? super HttpSignal> target, int max) {
        return http.drainTo(target, max);
    }

    public int drainSpans(Collection<? super SpanSignal> target, int max) {
        return spans.drainTo(target, max);
    }

    public int drainLogs(Collection<? super LogSignal> target, int max) {
        return logs.drainTo(target, max);
    }

    public long dropped(SignalType type) {
        return dropped.get(type).sum();
    }

    public int size(SignalType type) {
        return switch (type) {
            case HTTP -> http.size();
            case SPAN -> spans.size();
            case LOG -> logs.size();
        };
    }

    public int capacity(SignalType type) {
        return switch (type) {
            case HTTP -> http.size() + http.remainingCapacity();
            case SPAN -> spans.size() + spans.remainingCapacity();
            case LOG -> logs.size() + logs.remainingCapacity();
        };
    }

    private static SignalType typeOf(Signal signal) {
        return switch (signal) {
            case HttpSignal s -> SignalType.HTTP;
            case SpanSignal s -> SignalType.SPAN;
            case LogSignal s -> SignalType.LOG;
        };
    }
}

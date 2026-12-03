package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.instance.InstanceHeartbeat;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.InstanceId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Single daemon thread that periodically drains the {@link SignalBuffer}, aggregates HTTP signals and writes batches
 * to the stores (LLD §8.1). Failures are caught per store, counted and logged at WARN at most once per minute.
 */
public final class SignalFlusher {

    public static final String THREAD_NAME = "optic-flusher";
    public static final String INTERNAL_TAG = "optic.internal";

    private static final Logger log = LoggerFactory.getLogger(SignalFlusher.class);
    private static final long WARN_INTERVAL_MILLIS = 60_000;

    private final SignalBuffer buffer;
    private final SignalStores stores;
    private final InstanceIdentity identity;
    private final InstanceHeartbeat heartbeat;
    private final Clock clock;
    private final Duration interval;
    private final List<FlushHook> hooks;
    private final HttpAggregator aggregator;
    private final MeterRegistry registry;
    private final Timer flushTimer;
    private final Map<String, Counter> failureCounters = new ConcurrentHashMap<>();
    private final AtomicLong lastWarning = new AtomicLong(Long.MIN_VALUE);
    private @Nullable ScheduledExecutorService executor;

    public SignalFlusher(
            SignalBuffer buffer,
            SignalStores stores,
            InstanceIdentity identity,
            Clock clock,
            Settings settings,
            List<FlushHook> hooks,
            MeterRegistry registry) {
        this.buffer = buffer;
        this.stores = stores;
        this.identity = identity;
        this.heartbeat = new InstanceHeartbeat(identity, stores.instances(), clock);
        this.clock = clock;
        this.interval = settings.interval();
        this.hooks = List.copyOf(hooks);
        this.aggregator = new HttpAggregator(settings.resolution());
        this.registry = registry;
        this.flushTimer = Timer.builder("optic.flush.duration")
                .description("Time taken by one Optic flush")
                .tag(INTERNAL_TAG, "true")
                .register(registry);
    }

    public synchronized void start() {
        if (executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, THREAD_NAME);
            thread.setDaemon(true);
            return thread;
        });
        long periodMillis = interval.toMillis();
        executor.scheduleWithFixedDelay(this::flushSafely, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
    }

    /** Stops the thread and runs a final flush so buffered signals are not lost on shutdown. */
    public synchronized void stop() {
        ScheduledExecutorService running = executor;
        if (running == null) {
            return;
        }
        executor = null;
        running.shutdown();
        try {
            if (!running.awaitTermination(5, TimeUnit.SECONDS)) {
                running.shutdownNow();
            }
        } catch (InterruptedException e) {
            running.shutdownNow();
            Thread.currentThread().interrupt();
        }
        flushSafely();
    }

    public synchronized boolean isRunning() {
        return executor != null;
    }

    /** Drains the buffer and writes to the stores once. Called by the flusher thread; public for tests. */
    public synchronized void flush() {
        long startNanos = System.nanoTime();
        Instant now = clock.instant();
        InstanceId instance = identity.current();

        List<HttpSignal> http = new ArrayList<>();
        buffer.drainHttp(http, buffer.capacity(SignalType.HTTP));
        http.forEach(aggregator::add);
        var buckets = aggregator.drain(instance);
        if (!buckets.isEmpty()) {
            write("metrics", () -> stores.metrics().writeHttp(buckets));
        }

        List<SpanSignal> spans = new ArrayList<>();
        buffer.drainSpans(spans, buffer.capacity(SignalType.SPAN));
        if (!spans.isEmpty()) {
            write(
                    "traces",
                    () -> stores.traces()
                            .write(spans.stream().map(SpanSignal::span).toList()));
        }

        List<LogSignal> logs = new ArrayList<>();
        buffer.drainLogs(logs, buffer.capacity(SignalType.LOG));
        if (!logs.isEmpty()) {
            write(
                    "logs",
                    () -> stores.logs()
                            .write(logs.stream().map(LogSignal::record).toList()));
        }

        for (FlushHook hook : hooks) {
            write("hook", () -> hook.onFlush(now, instance));
        }
        write("instances", heartbeat::beat);
        flushTimer.record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    private void flushSafely() {
        try {
            flush();
        } catch (RuntimeException e) {
            // Boundary: an exception escaping here would silently kill the scheduled task.
            warn("Optic flush failed", e);
        }
    }

    private void write(String store, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException e) {
            failureCounters
                    .computeIfAbsent(
                            store,
                            name -> Counter.builder("optic.store.write.failures")
                                    .description("Failed Optic store writes")
                                    .tag("store", name)
                                    .tag(INTERNAL_TAG, "true")
                                    .register(registry))
                    .increment();
            warn("Optic could not write to the " + store + " store; data was dropped", e);
        }
    }

    private void warn(String message, RuntimeException e) {
        long now = System.currentTimeMillis();
        long last = lastWarning.get();
        if (now - last >= WARN_INTERVAL_MILLIS && lastWarning.compareAndSet(last, now)) {
            log.warn(message, e);
        }
    }

    /**
     * Flusher timing.
     *
     * @param interval time between flushes
     * @param resolution HTTP bucket size
     */
    public record Settings(Duration interval, Duration resolution) {}
}

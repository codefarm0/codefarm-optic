package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.InstanceInfo;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/**
 * Single daemon thread that periodically drains the {@link SignalBuffer}, aggregates HTTP signals and hands one batch
 * to the {@link SignalSink} (LLD §8.1, §20.3). While the sink still works on the previous batch, spans and logs stay in
 * their bounded buffers; HTTP signals are aggregated all the same, because buckets are small.
 */
public final class SignalFlusher {

    public static final String THREAD_NAME = "optic-flusher";
    public static final String INTERNAL_TAG = "optic.internal";

    /** HTTP buckets older than this are given up while the sink isn't ready. */
    static final Duration MAX_HTTP_BACKLOG = Duration.ofMinutes(5);

    private final SignalBuffer buffer;
    private final SignalSink sink;
    private final InstanceIdentity identity;
    private final Clock clock;
    private final Settings settings;
    private final List<SampleSource> samplers;
    private final HttpAggregator aggregator;
    private final FlushFailures failures;
    private final Timer flushTimer;
    /** Guards start and stop only: stopping must not wait for a flush that is stuck in a slow sink. */
    private final Object lifecycle = new Object();

    private @Nullable ScheduledExecutorService executor;
    private volatile long expiredBuckets;

    public SignalFlusher(
            SignalBuffer buffer,
            SignalSink sink,
            InstanceIdentity identity,
            Clock clock,
            Settings settings,
            List<SampleSource> samplers,
            MeterRegistry registry) {
        this.buffer = buffer;
        this.sink = sink;
        this.identity = identity;
        this.clock = clock;
        this.settings = settings;
        this.samplers = List.copyOf(samplers);
        this.aggregator = new HttpAggregator(settings.resolution());
        this.failures = new FlushFailures(registry);
        this.flushTimer = Timer.builder("optic.flush.duration")
                .description("Time taken by one Optic flush")
                .tag(INTERNAL_TAG, "true")
                .register(registry);
    }

    public void start() {
        synchronized (lifecycle) {
            if (executor != null) {
                return;
            }
            sink.open();
            executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, THREAD_NAME);
                thread.setDaemon(true);
                return thread;
            });
            long periodMillis = settings.interval().toMillis();
            executor.scheduleWithFixedDelay(this::flushSafely, periodMillis, periodMillis, TimeUnit.MILLISECONDS);
        }
    }

    /** Stops the thread and runs a final flush so buffered signals are not lost on shutdown. */
    public void stop() {
        synchronized (lifecycle) {
            ScheduledExecutorService running = executor;
            if (running == null) {
                return;
            }
            executor = null;
            Duration patience = sink.prepareShutdown();
            running.shutdown();
            try {
                if (!running.awaitTermination(patience.toMillis(), TimeUnit.MILLISECONDS)) {
                    running.shutdownNow();
                }
            } catch (InterruptedException e) {
                running.shutdownNow();
                Thread.currentThread().interrupt();
            }
            flushSafely();
        }
    }

    public boolean isRunning() {
        synchronized (lifecycle) {
            return executor != null;
        }
    }

    /** HTTP buckets given up because the sink wasn't ready for {@link #MAX_HTTP_BACKLOG}. */
    public long expiredBuckets() {
        return expiredBuckets;
    }

    /** Hands everything buffered to the sink once, if it is ready. Called by the flusher thread; public for tests. */
    public synchronized void flush() {
        long startNanos = System.nanoTime();
        List<HttpSignal> http = new ArrayList<>();
        buffer.drainHttp(http, buffer.capacity(SignalType.HTTP));
        http.forEach(aggregator::add);
        if (sink.isReady()) {
            sink.accept(nextBatch());
        } else {
            expiredBuckets += aggregator.discardBefore(clock.instant().minus(MAX_HTTP_BACKLOG));
        }
        flushTimer.record(System.nanoTime() - startNanos, TimeUnit.NANOSECONDS);
    }

    private FlushBatch nextBatch() {
        Instant now = clock.instant();
        InstanceId instance = identity.current();
        List<SpanSignal> spans = new ArrayList<>();
        buffer.drainSpans(spans, buffer.capacity(SignalType.SPAN));
        List<LogSignal> logs = new ArrayList<>();
        buffer.drainLogs(logs, buffer.capacity(SignalType.LOG));
        List<BusinessSample> samples = new ArrayList<>();
        for (SampleSource sampler : samplers) {
            failures.guard("business", () -> samples.addAll(sampler.sample(now, instance)));
        }
        return new FlushBatch(
                new InstanceInfo(instance, identity.version(), now),
                aggregator.drain(instance),
                samples,
                spans.stream().map(SpanSignal::span).toList(),
                logs.stream().map(LogSignal::record).toList());
    }

    private void flushSafely() {
        try {
            flush();
        } catch (RuntimeException e) {
            // Boundary: an exception escaping here would silently kill the scheduled task.
            failures.warn("Optic flush failed", e);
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

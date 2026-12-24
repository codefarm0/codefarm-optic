package in.codefarm.optic.collect.remote;

import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.collect.buffer.SignalSink;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends batches to another Optic (LLD §20.3). Runs on the flusher thread only, so a slow or missing receiver never
 * reaches the application. Uses the JDK's client, which isn't instrumented: sending creates no spans of its own.
 */
public final class RemoteSink implements SignalSink {

    private static final Logger log = LoggerFactory.getLogger(RemoteSink.class);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration FIRST_RETRY = Duration.ofSeconds(2);
    private static final Duration LONGEST_RETRY = Duration.ofSeconds(30);
    private static final Duration MISCONFIGURED_RETRY = Duration.ofSeconds(60);
    private static final Duration REFUSED_WARN_INTERVAL = Duration.ofSeconds(60);

    private final Settings settings;
    private final Clock clock;
    private final HttpClient client;
    private final WireWriter writer;
    private final Deque<FlushBatch> waiting = new ArrayDeque<>();
    private final LongAdder sent = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final LongAdder dropped = new LongAdder();

    private @Nullable Request current;
    private long nextSequence = 1;
    private Duration retryDelay = FIRST_RETRY;
    private Instant nextAttempt = Instant.MIN;
    private Instant nextRefusedWarning = Instant.MIN;
    private boolean everConnected;
    private @Nullable Problem problem;
    /** {@link System#nanoTime()} by which the last attempt must end; {@code null} while running. */
    private volatile @Nullable Long shutdownDeadline;

    public RemoteSink(Settings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
        this.client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.writer = new WireWriter(UUID.randomUUID().toString(), settings.opticVersion(), settings.resolution());
    }

    @Override
    public void open() {
        shutdownDeadline = null;
    }

    @Override
    public boolean isReady() {
        sendWaiting();
        return current == null && waiting.isEmpty();
    }

    @Override
    public void accept(FlushBatch batch) {
        int size = batch.size();
        for (int from = 0; from == 0 || from < size; from += WireFormat.MAX_RECORDS) {
            waiting.add(batch.slice(from, Math.min(size, from + WireFormat.MAX_RECORDS)));
        }
        sendWaiting();
    }

    /** A request still running is interrupted at once; the final flush repeats it with the same sequence number. */
    @Override
    public Duration prepareShutdown() {
        shutdownDeadline = System.nanoTime() + SHUTDOWN_TIMEOUT.toNanos();
        return Duration.ZERO;
    }

    /** Records the receiver has accepted. */
    public long sent() {
        return sent.sum();
    }

    /** Requests that failed, including ones repeated later. */
    public long failures() {
        return failures.sum();
    }

    /** Records the receiver refused. */
    public long dropped() {
        return dropped.sum();
    }

    private void sendWaiting() {
        while (isAttemptDue()) {
            if (current == null) {
                current = nextRequest();
            }
            if (current == null || !settle(current)) {
                return;
            }
            current = null;
        }
    }

    private boolean isAttemptDue() {
        if (shutdownDeadline != null) {
            return remainingShutdownNanos() > 0;
        }
        Instant now = clock.instant();
        // The second part covers a system clock that was set back.
        return !now.isBefore(nextAttempt) || nextAttempt.isAfter(now.plus(MISCONFIGURED_RETRY));
    }

    private @Nullable Request nextRequest() {
        while (!waiting.isEmpty()) {
            FlushBatch batch = waiting.removeFirst();
            byte[] json = WireFormat.toJson(writer.write(batch, nextSequence));
            if (json.length <= WireFormat.MAX_BYTES) {
                nextSequence++;
                return new Request(WireFormat.gzip(json), batch.size());
            }
            if (batch.size() < 2) {
                dropped.add(batch.size());
                continue;
            }
            int middle = batch.size() / 2;
            waiting.addFirst(batch.slice(middle, batch.size()));
            waiting.addFirst(batch.slice(0, middle));
        }
        return null;
    }

    /** Sends one request; returns {@code false} if it has to be repeated later. */
    private boolean settle(Request request) {
        int status;
        try {
            status = post(request);
        } catch (IOException e) {
            String reason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return retryLater(Problem.UNREACHABLE, reason);
        } catch (InterruptedException e) {
            // Shutdown: the final flush runs on another thread and repeats this request.
            Thread.currentThread().interrupt();
            return false;
        }
        return switch (status) {
            case 202 -> {
                accepted(request);
                yield true;
            }
            case 400, 413 -> {
                refused(request, status);
                yield true;
            }
            case 401, 403 -> retryLater(Problem.NOT_ALLOWED, "HTTP " + status);
            case 426 -> retryLater(Problem.OLD_RECEIVER, "HTTP " + status);
            default ->
                retryLater(status == 429 || status >= 500 ? Problem.UNREACHABLE : Problem.NOT_OPTIC, "HTTP " + status);
        };
    }

    private int post(Request request) throws IOException, InterruptedException {
        HttpRequest.Builder post = HttpRequest.newBuilder(settings.endpoint())
                .timeout(requestTimeout())
                .header("Content-Type", "application/json")
                .header("Content-Encoding", "gzip")
                .header(WireFormat.PROTOCOL_HEADER, Integer.toString(WireFormat.PROTOCOL))
                .POST(HttpRequest.BodyPublishers.ofByteArray(request.body()));
        if (settings.token() != null) {
            post.header("Authorization", "Bearer " + settings.token());
        }
        return client.send(post.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private Duration requestTimeout() {
        if (shutdownDeadline == null) {
            return REQUEST_TIMEOUT;
        }
        return Duration.ofNanos(Math.max(1, remainingShutdownNanos()));
    }

    private long remainingShutdownNanos() {
        Long deadline = shutdownDeadline;
        return deadline == null ? Long.MAX_VALUE : deadline - System.nanoTime();
    }

    private void accepted(Request request) {
        sent.add(request.records());
        retryDelay = FIRST_RETRY;
        nextAttempt = Instant.MIN;
        if (!everConnected) {
            log.info("Optic is connected to {}", settings.url());
        } else if (problem != null) {
            log.info("Optic is connected to {} again", settings.url());
        }
        everConnected = true;
        problem = null;
    }

    private void refused(Request request, int status) {
        failures.increment();
        dropped.add(request.records());
        Instant now = clock.instant();
        if (!now.isBefore(nextRefusedWarning)) {
            nextRefusedWarning = now.plus(REFUSED_WARN_INTERVAL);
            log.warn(
                    "Optic at {} refused {} records (HTTP {}); they were dropped",
                    settings.url(),
                    request.records(),
                    status);
        }
    }

    private boolean retryLater(Problem now, String reason) {
        failures.increment();
        Duration delay = now == Problem.UNREACHABLE ? retryDelay : MISCONFIGURED_RETRY;
        nextAttempt = clock.instant().plus(delay);
        if (now == Problem.UNREACHABLE) {
            Duration doubled = retryDelay.multipliedBy(2);
            retryDelay = doubled.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : doubled;
        }
        if (now != problem) {
            problem = now;
            log.warn("Optic cannot send data to {} ({}): {}", settings.url(), reason, now.advice);
        }
        return false;
    }

    private record Request(byte[] body, int records) {}

    /** Why the receiver doesn't take data. Logged once, until it changes. */
    private enum Problem {
        UNREACHABLE("it is down or busy. Optic keeps trying; when its buffers are full, new data is dropped"),
        NOT_ALLOWED("set the same optic.token on both sides. Containers and other machines always need one"),
        NOT_OPTIC("no Optic accepts data there. Check optic.url, and optic.ingest.enabled on the receiver"),
        OLD_RECEIVER("it runs an older version of Optic. Upgrade the receiver first");

        private final String advice;

        Problem(String advice) {
            this.advice = advice;
        }
    }

    /**
     * Where and how to send.
     *
     * @param url address of the receiving Optic, e.g. {@code http://localhost:8080/optic}
     * @param token shared secret, if any
     * @param opticVersion version of this Optic, if known
     * @param resolution size of this Optic's HTTP buckets
     */
    public record Settings(
            URI url, @Nullable String token, @Nullable String opticVersion, Duration resolution) {

        URI endpoint() {
            String base = url.toString();
            return URI.create((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + WireFormat.PATH);
        }

        /** Leaves out the token. */
        @Override
        public String toString() {
            return "Settings[url=" + url + "]";
        }
    }
}

package in.codefarm.optic.collect.remote;

import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.log;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.testing.MutableClock;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RemoteSinkTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(30));
    private final BatchReader reader = new BatchReader(clock, Duration.ofSeconds(10), Duration.ofHours(1));
    private final List<ReceivedBatch> received = new CopyOnWriteArrayList<>();
    private final List<HttpExchange> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 202;
    private volatile CountDownLatch answer = new CountDownLatch(0);
    private HttpServer server;
    private RemoteSink sink;

    @BeforeEach
    void startReceiver() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable);
            thread.setDaemon(true);
            return thread;
        }));
        server.createContext("/optic/api/ingest", this::handle);
        server.start();
        sink = sinkFor("http://localhost:" + server.getAddress().getPort() + "/optic/");
        sink.open();
    }

    @AfterEach
    void stopReceiver() {
        answer.countDown();
        server.stop(0);
    }

    @Test
    void sendsABatchWithProtocolAndToken() {
        assertThat(sink.isReady()).isTrue();
        sink.accept(batch(1));

        assertThat(received).singleElement().satisfies(batch -> {
            assertThat(batch.batch().logs()).hasSize(1);
            assertThat(batch.batch().instance().id()).isEqualTo(PAYMENTS);
        });
        var headers = requests.getFirst().getRequestHeaders();
        assertThat(headers.getFirst("X-Optic-Protocol")).isEqualTo("1");
        assertThat(headers.getFirst("Authorization")).isEqualTo("Bearer secret");
        assertThat(headers.getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(sink.sent()).isEqualTo(1);
        assertThat(sink.isReady()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({"429, 2", "503, 2", "500, 2", "401, 60", "403, 60", "404, 60", "302, 60", "426, 60"})
    void repeatsTheSameBatchLater(int failure, int seconds) {
        status = failure;
        sink.accept(batch(1));
        assertThat(sink.isReady()).isFalse();
        clock.advance(Duration.ofSeconds(seconds - 1));
        assertThat(sink.isReady()).isFalse();
        assertThat(requests).hasSize(1);

        status = 202;
        clock.advance(Duration.ofSeconds(1));

        assertThat(sink.isReady()).isTrue();
        assertThat(received).extracting(ReceivedBatch::sequence).containsExactly(1L, 1L);
        assertThat(sink.failures()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"400", "413"})
    void dropsARefusedBatch(int refusal) {
        status = refusal;
        sink.accept(batch(3));

        assertThat(sink.dropped()).isEqualTo(3);
        assertThat(sink.isReady()).isTrue();
        assertThat(requests).hasSize(1);
    }

    @Test
    void doublesTheWaitUpToThirtySeconds() {
        status = 503;
        sink.accept(batch(1));
        for (int seconds : List.of(2, 4, 8, 16, 30, 30)) {
            int before = requests.size();
            clock.advance(Duration.ofSeconds(seconds - 1));
            sink.isReady();
            assertThat(requests).hasSize(before);
            clock.advance(Duration.ofSeconds(1));
            sink.isReady();
            assertThat(requests).hasSize(before + 1);
        }
    }

    @Test
    void waitsForAReceiverThatIsNotThere() throws IOException {
        int port = server.getAddress().getPort();
        server.stop(0);
        sink.accept(batch(1));
        assertThat(sink.isReady()).isFalse();

        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/optic/api/ingest", this::handle);
        server.start();
        clock.advance(Duration.ofSeconds(2));

        assertThat(sink.isReady()).isTrue();
        assertThat(received).hasSize(1);
    }

    @Test
    void splitsLargeBatches() {
        sink.accept(batch(12_000));

        assertThat(received).extracting(r -> r.batch().size()).containsExactly(5_000, 5_000, 2_000);
        assertThat(received).extracting(ReceivedBatch::sequence).containsExactly(1L, 2L, 3L);
    }

    @Test
    void splitsBatchesThatAreTooBigInBytes() {
        LogRecord line = log(T0, LogLevel.INFO, "x".repeat(4_000), null);
        sink.accept(batch(Collections.nCopies(5_000, line)));

        assertThat(received).hasSizeGreaterThan(1);
        assertThat(received.stream().mapToInt(r -> r.batch().size()).sum()).isEqualTo(5_000);
        assertThat(received).allSatisfy(r -> assertThat(r.bytes()).isLessThanOrEqualTo(WireFormat.MAX_BYTES));
    }

    @Test
    void makesOneLastAttemptWithinTwoSecondsOnShutdown() {
        status = 503;
        sink.accept(batch(1));
        answer = new CountDownLatch(1);

        long start = System.nanoTime();
        assertThat(sink.prepareShutdown()).isZero();
        assertThat(sink.isReady()).isFalse();

        assertThat(Duration.ofNanos(System.nanoTime() - start))
                .isBetween(Duration.ofMillis(1_500), Duration.ofSeconds(3));
        assertThat(requests).hasSize(2);
    }

    @Test
    void sendsAgainAfterARestart() {
        sink.prepareShutdown();
        sink.open();
        sink.accept(batch(1));

        assertThat(received).hasSize(1);
    }

    private void handle(HttpExchange exchange) throws IOException {
        requests.add(exchange);
        try {
            received.add(reader.read(exchange.getRequestBody()));
            answer.await(5, TimeUnit.SECONDS);
        } catch (BatchRefusedException e) {
            throw new IOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        exchange.sendResponseHeaders(status, -1);
        exchange.close();
    }

    private RemoteSink sinkFor(String url) {
        return new RemoteSink(
                new RemoteSink.Settings(URI.create(url), "secret", "0.2.0", Duration.ofSeconds(10)), clock);
    }

    private static FlushBatch batch(int lines) {
        return batch(Collections.nCopies(lines, log(PAYMENTS, T0, LogLevel.INFO, "line", null)));
    }

    private static FlushBatch batch(List<LogRecord> logs) {
        return new FlushBatch(new InstanceInfo(PAYMENTS, null, T0), List.of(), List.of(), List.of(), logs);
    }
}

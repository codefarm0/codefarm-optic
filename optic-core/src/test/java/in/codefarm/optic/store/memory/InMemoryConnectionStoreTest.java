package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.ConnectionBucket;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.testing.Fixtures;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class InMemoryConnectionStoreTest {

    private static final InstanceId SHOP = Fixtures.INSTANCE_A;
    private static final InstanceId LEDGER = new InstanceId("ledger", "host-l", 8082, T0);

    private final MutableClock clock = new MutableClock(T0);
    private final InMemoryConnectionStore store = storeOf(10);

    @Test
    void countsACallWhicheverSideReportsFirst() {
        store.write(List.of(client("t1", "pay", 100, false)));
        assertThat(all()).isEmpty();
        store.write(List.of(server("t1", PAYMENTS)));
        store.write(List.of(server("t2", PAYMENTS)));
        store.write(List.of(client("t2", "pay", 300, true)));

        ConnectionBucket bucket = onlyBucket();
        assertThat(bucket.caller()).isEqualTo("shop");
        assertThat(bucket.called()).isEqualTo("payments");
        assertThat(bucket.count()).isEqualTo(2);
        assertThat(bucket.errors()).isEqualTo(1);
        assertThat(bucket.latency().max()).isEqualTo(Duration.ofMillis(300));
        assertThat(bucket.failedTrace()).isEqualTo("t2");
        assertThat(bucket.slowestTrace()).isEqualTo("t2");
        assertThat(bucket.latestTrace()).isEqualTo("t2");
    }

    @Test
    void callNobodyAnsweredCountsForItsHostAfterAWhile() {
        store.write(List.of(client("t1", "api.stripe.com", 100, false)));
        clock.advance(InMemoryConnectionStore.PATIENCE.minusSeconds(1));
        assertThat(all()).isEmpty();
        clock.advance(Duration.ofSeconds(1));

        assertThat(onlyBucket().called()).isEqualTo("api.stripe.com");
    }

    @Test
    void failedCallsToAKnownServiceThatIsDownCountForThatService() {
        answered("t1", "pay", PAYMENTS);
        store.write(List.of(client("t2", "pay", 1, true)));
        clock.advance(InMemoryConnectionStore.PATIENCE);

        assertThat(all()).extracting(ConnectionBucket::called).containsOnly("payments");
        assertThat(all().stream().mapToLong(ConnectionBucket::errors).sum()).isEqualTo(1);
    }

    @Test
    void doesNotGuessWhenOneHostLeadsToSeveralServices() {
        answered("t1", "localhost", PAYMENTS);
        answered("t2", "localhost", LEDGER);
        store.write(List.of(client("t3", "localhost", 1, true)));
        clock.advance(InMemoryConnectionStore.PATIENCE);

        assertThat(all())
                .extracting(ConnectionBucket::called)
                .containsExactlyInAnyOrder("payments", "ledger", "localhost");
    }

    @Test
    void ignoresCallsToItselfAndSpansThatAreNoCalls() {
        answered("t1", "self", SHOP);
        store.write(List.of(Fixtures.span("t2", "root", null, T0, 5), Fixtures.span("t2", "inner", "root", T0, 5)));
        clock.advance(InMemoryConnectionStore.PATIENCE);

        assertThat(all()).isEmpty();
    }

    @Test
    void keepsConnectionsForTheRetentionOnly() {
        answered("t1", "pay", PAYMENTS);
        clock.advance(Duration.ofMinutes(59));
        assertThat(all()).hasSize(1);
        clock.advance(Duration.ofMinutes(2));

        assertThat(all()).isEmpty();
    }

    @Test
    void dropsAndCountsConnectionsAboveTheLimitUntilOldOnesMakeRoom() {
        InMemoryConnectionStore small = storeOf(1);
        small.write(List.of(client("t1", "pay", 1, false), server("t1", PAYMENTS)));
        small.write(List.of(client("t2", "led", 1, false), server("t2", LEDGER)));
        assertThat(small.connectionCount()).isEqualTo(1);
        assertThat(small.droppedCalls()).isEqualTo(1);

        clock.advance(Duration.ofHours(2));
        small.write(List.of(client("t3", "led", 1, false), server("t3", LEDGER)));
        assertThat(small.find(T0, clock.instant().plusSeconds(60)))
                .extracting(ConnectionBucket::called)
                .containsExactly("ledger");
    }

    @Test
    void settlesTheOldestCallsEarlyWhenTooManyWait() {
        List<SpanRecord> calls = new ArrayList<>();
        for (int i = 0; i < InMemoryConnectionStore.MAX_PENDING + 5; i++) {
            calls.add(client("t" + i, "pay", 1, false));
        }
        store.write(calls);

        assertThat(all().stream().mapToLong(ConnectionBucket::count).sum()).isEqualTo(5);
    }

    private InMemoryConnectionStore storeOf(int maxConnections) {
        return new InMemoryConnectionStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), maxConnections);
    }

    private void answered(String traceId, String host, InstanceId by) {
        store.write(List.of(client(traceId, host, 10, false), server(traceId, by)));
    }

    private List<ConnectionBucket> all() {
        return store.find(Instant.EPOCH, clock.instant().plusSeconds(60));
    }

    private ConnectionBucket onlyBucket() {
        assertThat(all()).hasSize(1);
        return all().getFirst();
    }

    private SpanRecord client(String traceId, String host, long millis, boolean error) {
        return span(traceId, "call", "root", SpanKind.CLIENT, SHOP, millis, error, Map.of("client.name", host));
    }

    private SpanRecord server(String traceId, InstanceId instance) {
        return span(traceId, "answer", "call", SpanKind.SERVER, instance, 1, false, Map.of());
    }

    private SpanRecord span(
            String traceId,
            String id,
            String parent,
            SpanKind kind,
            InstanceId instance,
            long millis,
            boolean error,
            Map<String, String> attributes) {
        return new SpanRecord(
                traceId,
                id,
                parent,
                "http get",
                kind,
                instance,
                clock.instant(),
                Duration.ofMillis(millis),
                error ? SpanStatus.ERROR : SpanStatus.OK,
                null,
                null,
                attributes);
    }
}

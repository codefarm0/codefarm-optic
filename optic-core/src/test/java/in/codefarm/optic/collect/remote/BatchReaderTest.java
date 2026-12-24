package in.codefarm.optic.collect.remote;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.bucket;
import static in.codefarm.optic.testing.Fixtures.from;
import static in.codefarm.optic.testing.Fixtures.latencies;
import static in.codefarm.optic.testing.Fixtures.log;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.model.BusinessMetricType;
import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.testing.MutableClock;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BatchReaderTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final String SPAN_ID = "00f067aa0ba902b7";

    private final MutableClock clock = new MutableClock(T0.plusSeconds(30));
    private final BatchReader reader = new BatchReader(clock, Duration.ofSeconds(10), Duration.ofHours(1));
    private final WireWriter writer = new WireWriter("sender-1", "0.2.0", Duration.ofSeconds(5));

    @Test
    void readsBackWhatWasWritten() throws Exception {
        HttpBucket http = bucket(PAYMENTS, GET_ORDERS, T0, 2, 10, 900);
        var business = new BusinessSample(
                PAYMENTS, "payment.duration", BusinessMetricType.TIMER, Map.of("kind", "card"), T0, 2, latencies(5, 7));
        SpanRecord span = from(PAYMENTS, span(TRACE_ID, SPAN_ID, null, T0.plusNanos(123_456), 10));
        LogRecord log = log(PAYMENTS, T0.plusNanos(1_001), LogLevel.WARN, "Zahlung läuft ✓", TRACE_ID);

        ReceivedBatch received = read(batch(List.of(http), List.of(business), List.of(span), List.of(log)));

        assertThat(received.sender()).isEqualTo("sender-1");
        assertThat(received.sequence()).isEqualTo(7);
        assertThat(received.rejected()).isZero();
        assertThat(received.batch().http()).containsExactly(http);
        assertThat(received.batch().business()).containsExactly(business);
        assertThat(received.batch().spans()).containsExactly(span);
        assertThat(received.batch().logs()).containsExactly(log);
    }

    @Test
    void usesTheReceiversClockForTheLastContact() throws Exception {
        InstanceInfo instance =
                read(batch(List.of(), List.of(), List.of(), List.of())).batch().instance();

        assertThat(instance.lastHeartbeat()).isEqualTo(clock.instant());
        assertThat(instance.version()).isEqualTo("1.4");
        assertThat(instance.remote()).isEqualTo(new InstanceInfo.Remote("0.2.0", Duration.ofSeconds(5)));
    }

    @Test
    void movesSmallerBucketsIntoItsOwn() throws Exception {
        ReceivedBatch received = read(batch(
                List.of(bucket(PAYMENTS, GET_ORDERS, T0.plusSeconds(5), 1, 10)), List.of(), List.of(), List.of()));

        assertThat(received.batch().http().getFirst().bucketStart()).isEqualTo(T0);
    }

    @Test
    void leavesOutRecordsWithInvalidIdsOrTimes() throws Exception {
        var future = clock.instant().plus(Duration.ofMinutes(6));
        var expired = clock.instant().minus(Duration.ofMinutes(61));

        ReceivedBatch received = read(batch(
                List.of(bucket(PAYMENTS, GET_ORDERS, future, 1, 10), bucket(PAYMENTS, GET_ORDERS, expired, 1, 10)),
                List.of(),
                List.of(
                        span("<script>", SPAN_ID, null, T0, 1),
                        span(TRACE_ID, "nope", null, T0, 1),
                        span(TRACE_ID, SPAN_ID, null, T0, 1)),
                List.of()));

        assertThat(received.rejected()).isEqualTo(4);
        assertThat(received.batch().size()).isEqualTo(1);
    }

    @Test
    void keepsLogLinesWithAnUnknownTraceIdFormat() throws Exception {
        ReceivedBatch received =
                read(batch(List.of(), List.of(), List.of(), List.of(log(T0, LogLevel.INFO, "hi", "request-17"))));

        assertThat(received.batch().logs())
                .singleElement()
                .extracting(LogRecord::traceId)
                .isNull();
    }

    @Test
    void cutsLongValues() throws Exception {
        ReceivedBatch received =
                read(batch(List.of(), List.of(), List.of(), List.of(log(T0, LogLevel.INFO, "x".repeat(10_000), null))));

        assertThat(received.batch().logs().getFirst().message()).hasSize(LogRecord.MAX_MESSAGE_LENGTH);
    }

    @Test
    void ignoresUnknownFieldsAndMissingLists() throws Exception {
        ReceivedBatch received = read(json("""
                {"sender":"s","sequence":1,"new":{"a":1},
                 "instance":{"application":"a","host":"h","port":1,"startedAtMillis":0,"later":true}}"""));

        assertThat(received.batch().size()).isZero();
    }

    @Test
    void refusesWhatIsNotABatch() {
        assertRefused(json("[1,2"), false);
        assertRefused(json("null"), false);
        assertRefused(json("{\"sender\":\"s\"}"), false);
        assertThatThrownBy(() -> read(new ByteArrayInputStream("plain text".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IOException.class);
    }

    @Test
    void refusesACompressedBomb() {
        byte[] bomb = WireFormat.gzip(new byte[64 * 1024 * 1024]);

        assertThat(bomb.length).isLessThan(100_000);
        assertRefused(new ByteArrayInputStream(bomb), true);
    }

    @Test
    void refusesTooManyRecords() {
        LogRecord line = log(T0, LogLevel.INFO, "x", null);

        assertRefused(
                encoded(batch(List.of(), List.of(), List.of(), Collections.nCopies(WireFormat.MAX_RECORDS + 1, line))),
                true);
    }

    private void assertRefused(InputStream body, boolean tooLarge) {
        assertThatThrownBy(() -> read(body))
                .isInstanceOfSatisfying(
                        BatchRefusedException.class,
                        e -> assertThat(e.isTooLarge()).isEqualTo(tooLarge));
    }

    private ReceivedBatch read(FlushBatch batch) throws Exception {
        return read(encoded(batch));
    }

    private ReceivedBatch read(InputStream body) throws Exception {
        return reader.read(body);
    }

    private InputStream encoded(FlushBatch batch) {
        return new ByteArrayInputStream(WireFormat.gzip(WireFormat.toJson(writer.write(batch, 7))));
    }

    private static InputStream json(String json) {
        return new ByteArrayInputStream(WireFormat.gzip(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static FlushBatch batch(
            List<HttpBucket> http, List<BusinessSample> business, List<SpanRecord> spans, List<LogRecord> logs) {
        return new FlushBatch(new InstanceInfo(PAYMENTS, "1.4", T0), http, business, spans, logs);
    }
}

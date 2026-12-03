package in.codefarm.optic.collect.trace;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalType;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.common.AttributesBuilder;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.sdk.testing.trace.TestSpanData;
import io.opentelemetry.sdk.trace.data.EventData;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.data.StatusData;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class SpanMapperTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");

    private final SpanMapper mapper = new SpanMapper(
            new InstanceIdentity("shop", "host-a", null, START),
            Pattern.compile("(?i).*(password|secret|token|authorization|cookie).*"));

    @Test
    void mapsIdentityTimingAndKind() {
        SpanRecord record = mapper.map(span(Attributes.empty(), StatusData.unset(), List.of(), true));

        assertThat(record.traceId()).isEqualTo(TRACE_ID);
        assertThat(record.parentSpanId()).isEqualTo("00f067aa0ba902b7");
        assertThat(record.kind()).isEqualTo(SpanKind.SERVER);
        assertThat(record.start()).isEqualTo(START);
        assertThat(record.duration()).isEqualTo(Duration.ofMillis(250));
        assertThat(record.instance().application()).isEqualTo("shop");
        assertThat(record.status()).isEqualTo(SpanStatus.UNSET);
    }

    @Test
    void rootSpanHasNoParent() {
        assertThat(mapper.map(span(Attributes.empty(), StatusData.ok(), List.of(), false))
                        .parentSpanId())
                .isNull();
    }

    @Test
    void redactsSensitiveKeysAndStripsQueryStrings() {
        Attributes attributes = Attributes.builder()
                .put("http.request.header.authorization", "Bearer abc")
                .put("db.password", "hunter2")
                .put("http.url", "https://shop.example/api/orders?card=4111&token=x")
                .put("url.query", "card=4111")
                .build();

        SpanRecord record = mapper.map(span(attributes, StatusData.unset(), List.of(), true));

        assertThat(record.attributes())
                .containsEntry("http.request.header.authorization", "***")
                .containsEntry("db.password", "***")
                .containsEntry("http.url", "https://shop.example/api/orders")
                .doesNotContainKey("url.query");
    }

    @Test
    void capsAttributeCountAndValueLength() {
        AttributesBuilder builder = Attributes.builder();
        for (int i = 0; i < 40; i++) {
            builder.put("key." + i, "x".repeat(300));
        }

        SpanRecord record = mapper.map(span(builder.build(), StatusData.unset(), List.of(), true));

        assertThat(record.attributes()).hasSize(SpanRecord.MAX_ATTRIBUTES);
        assertThat(record.attributes().values())
                .allSatisfy(value -> assertThat(value).hasSize(SpanRecord.MAX_ATTRIBUTE_VALUE_LENGTH));
    }

    @Test
    void copiesMicrometerUriIntoHttpRouteForServerSpans() {
        Attributes attributes = Attributes.of(AttributeKey.stringKey("uri"), "/api/orders/{id}");

        assertThat(mapper.map(span(attributes, StatusData.unset(), List.of(), true))
                        .attributes())
                .containsEntry(SpanMapper.ROUTE_ATTRIBUTE, "/api/orders/{id}");
    }

    @Test
    void takesErrorTypeAndMessageFromExceptionEvent() {
        EventData exception = EventData.create(
                START.toEpochMilli() * 1_000_000,
                "exception",
                Attributes.builder()
                        .put("exception.type", "com.shop.payment.PaymentTimeoutException")
                        .put("exception.message", "gateway timed out")
                        .build());

        SpanRecord record = mapper.map(span(Attributes.empty(), StatusData.error(), List.of(exception), true));

        assertThat(record.status()).isEqualTo(SpanStatus.ERROR);
        assertThat(record.errorType()).isEqualTo("PaymentTimeoutException");
        assertThat(record.errorMessage()).isEqualTo("gateway timed out");
    }

    @Test
    void micrometerExceptionTagMarksSpanAsError() {
        Attributes attributes = Attributes.of(AttributeKey.stringKey("exception"), "IllegalStateException");

        SpanRecord record = mapper.map(span(attributes, StatusData.unset(), List.of(), true));

        assertThat(record.status()).isEqualTo(SpanStatus.ERROR);
        assertThat(record.errorType()).isEqualTo("IllegalStateException");
        assertThat(mapper.map(span(
                                Attributes.of(AttributeKey.stringKey("exception"), "none"),
                                StatusData.unset(),
                                List.of(),
                                true))
                        .errorType())
                .isNull();
    }

    @Test
    void serverSpanWithServerErrorStatusIsAnError() {
        Attributes status504 = Attributes.of(AttributeKey.stringKey("status"), "504");
        Attributes status404 = Attributes.of(AttributeKey.stringKey("status"), "404");

        assertThat(mapper.map(span(status504, StatusData.unset(), List.of(), true))
                        .status())
                .isEqualTo(SpanStatus.ERROR);
        assertThat(mapper.map(span(status404, StatusData.unset(), List.of(), true))
                        .status())
                .isEqualTo(SpanStatus.UNSET);
    }

    @Test
    void exporterOffersSpansAndAlwaysSucceeds() {
        var buffer = new SignalBuffer(1, 1, 1);
        var exporter = new OpticSpanExporter(buffer, mapper);
        SpanData span = span(Attributes.empty(), StatusData.ok(), List.of(), false);

        assertThat(exporter.export(List.of(span, span)).isSuccess()).isTrue();
        assertThat(buffer.size(SignalType.SPAN)).isEqualTo(1);
        assertThat(buffer.dropped(SignalType.SPAN)).isEqualTo(1);
    }

    private static SpanData span(Attributes attributes, StatusData status, List<EventData> events, boolean withParent) {
        long start = START.getEpochSecond() * 1_000_000_000L;
        return TestSpanData.builder()
                .setSpanContext(SpanContext.create(
                        TRACE_ID, "b7ad6b7169203331", TraceFlags.getSampled(), TraceState.getDefault()))
                .setParentSpanContext(
                        withParent
                                ? SpanContext.create(
                                        TRACE_ID, "00f067aa0ba902b7", TraceFlags.getSampled(), TraceState.getDefault())
                                : SpanContext.getInvalid())
                .setName("http post /api/orders")
                .setKind(io.opentelemetry.api.trace.SpanKind.SERVER)
                .setStartEpochNanos(start)
                .setEndEpochNanos(start + 250_000_000L)
                .setAttributes(attributes)
                .setStatus(status)
                .setEvents(events)
                .setTotalRecordedEvents(events.size())
                .setHasEnded(true)
                .build();
    }
}

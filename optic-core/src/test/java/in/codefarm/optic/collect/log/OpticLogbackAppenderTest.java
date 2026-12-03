package in.codefarm.optic.collect.log;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import in.codefarm.optic.collect.buffer.LogSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OpticLogbackAppenderTest {

    private final LoggerContext context = new LoggerContext();
    private final SignalBuffer buffer = new SignalBuffer(1, 1, 10);
    private final LogEventMapper mapper =
            new LogEventMapper(new InstanceIdentity("shop", "host-a", null, Instant.EPOCH), "traceId", "spanId");
    private final OpticLogbackAppender appender = new OpticLogbackAppender(buffer, mapper, LogLevel.INFO);

    OpticLogbackAppenderTest() {
        context.setMDCAdapter(new LogbackMDCAdapter());
        appender.setContext(context);
        appender.start();
    }

    @Test
    void mapsMessageLevelThreadAndTraceIdsFromMdc() {
        LoggingEvent event = event("com.shop.OrderService", Level.WARN, "Payment slow for {}", "o-1");
        event.setMDCPropertyMap(Map.of("traceId", "4bf92f35", "spanId", "00f067aa"));

        appender.doAppend(event);

        LogRecord record = single();
        assertThat(record.message()).isEqualTo("Payment slow for o-1");
        assertThat(record.level()).isEqualTo(LogLevel.WARN);
        assertThat(record.logger()).isEqualTo("com.shop.OrderService");
        assertThat(record.thread()).isEqualTo("main");
        assertThat(record.traceId()).isEqualTo("4bf92f35");
        assertThat(record.spanId()).isEqualTo("00f067aa");
        assertThat(record.instance().application()).isEqualTo("shop");
    }

    @Test
    void capturesExceptionTypeAndStackTraceHead() {
        LoggingEvent event = event("com.shop.OrderService", Level.ERROR, "Order failed", null);
        event.setThrowableProxy(new ThrowableProxy(new IllegalStateException("boom", new RuntimeException("root"))));

        appender.doAppend(event);

        LogRecord record = single();
        assertThat(record.errorType()).isEqualTo("IllegalStateException");
        assertThat(record.stackTraceHead())
                .startsWith("java.lang.IllegalStateException: boom")
                .contains("\tat ");
        assertThat(record.stackTraceHead().lines().count()).isLessThanOrEqualTo(LogRecord.MAX_STACK_TRACE_LINES + 1);
    }

    @Test
    void skipsEventsBelowMinimumLevel() {
        appender.doAppend(event("com.shop.OrderService", Level.DEBUG, "noise", null));

        assertThat(drain()).isEmpty();
    }

    @Test
    void skipsOpticsOwnLoggersToAvoidFeedbackLoops() {
        appender.doAppend(event("in.codefarm.optic.collect.buffer.SignalFlusher", Level.WARN, "store failed", null));

        assertThat(drain()).isEmpty();
    }

    @Test
    void capturesApplicationsThatShareTheOpticNamespace() {
        appender.doAppend(event("in.codefarm.optic.sample.order.OrderService", Level.INFO, "Placed order", null));

        assertThat(single().message()).isEqualTo("Placed order");
    }

    @Test
    void truncatesLongMessages() {
        appender.doAppend(event("com.shop.Big", Level.INFO, "x".repeat(10_000), null));

        assertThat(single().message()).hasSize(LogRecord.MAX_MESSAGE_LENGTH);
    }

    private LoggingEvent event(String logger, Level level, String message, Object argument) {
        var event = new LoggingEvent();
        event.setLoggerName(logger);
        event.setLevel(level);
        event.setMessage(message);
        event.setArgumentArray(argument == null ? null : new Object[] {argument});
        event.setThreadName("main");
        event.setInstant(Instant.parse("2026-01-01T10:00:00Z"));
        event.setLoggerContext(context);
        return event;
    }

    private LogRecord single() {
        List<LogSignal> signals = drain();
        assertThat(signals).hasSize(1);
        return signals.getFirst().record();
    }

    private List<LogSignal> drain() {
        List<LogSignal> signals = new ArrayList<>();
        buffer.drainLogs(signals, 10);
        return signals;
    }
}

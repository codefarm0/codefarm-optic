package in.codefarm.optic.model;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A captured log event. Message (4 KB) and stack trace (20 lines) limits are applied by the log mapper. */
public record LogRecord(
        Instant timestamp,
        InstanceId instance,
        LogLevel level,
        String logger,
        String thread,
        String message,
        @Nullable String traceId,
        @Nullable String spanId,
        @Nullable String errorType,
        @Nullable String stackTraceHead) {

    public static final int MAX_MESSAGE_LENGTH = 4096;
    public static final int MAX_STACK_TRACE_LINES = 20;

    public LogRecord {
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(instance, "instance");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(logger, "logger");
        Objects.requireNonNull(thread, "thread");
        Objects.requireNonNull(message, "message");
    }
}

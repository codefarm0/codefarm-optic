package in.codefarm.optic.query;

import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * One log record as the UI shows it.
 *
 * @param timestamp event time
 * @param service application that logged it
 * @param instanceKey instance that logged it
 * @param level log level
 * @param logger logger name
 * @param thread thread name
 * @param message formatted message
 * @param traceId trace id from the MDC, if any
 * @param spanId span id from the MDC, if any
 * @param errorType exception simple class name, if any
 * @param stackTraceHead first lines of the stack trace, if any
 */
public record LogLine(
        Instant timestamp,
        String service,
        String instanceKey,
        LogLevel level,
        String logger,
        String thread,
        String message,
        @Nullable String traceId,
        @Nullable String spanId,
        @Nullable String errorType,
        @Nullable String stackTraceHead) {

    static LogLine of(LogRecord record) {
        return new LogLine(
                record.timestamp(),
                record.instance().application(),
                record.instance().key(),
                record.level(),
                record.logger(),
                record.thread(),
                record.message(),
                record.traceId(),
                record.spanId(),
                record.errorType(),
                record.stackTraceHead());
    }

    /** Logger name without the package, e.g. {@code OrderService}. */
    public String shortLogger() {
        int dot = logger.lastIndexOf('.');
        return dot < 0 ? logger : logger.substring(dot + 1);
    }
}

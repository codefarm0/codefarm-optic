package in.codefarm.optic.collect.log;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** Maps a Logback event to a {@link LogRecord}: 4 KB message, first 20 stack trace lines, trace ids from the MDC. */
public final class LogEventMapper {

    private final InstanceIdentity identity;
    private final String traceIdKey;
    private final String spanIdKey;

    public LogEventMapper(InstanceIdentity identity, String traceIdKey, String spanIdKey) {
        this.identity = identity;
        this.traceIdKey = traceIdKey;
        this.spanIdKey = spanIdKey;
    }

    public LogRecord map(ILoggingEvent event) {
        Map<String, String> mdc = event.getMDCPropertyMap();
        IThrowableProxy throwable = event.getThrowableProxy();
        return new LogRecord(
                event.getInstant(),
                identity.current(),
                level(event.getLevel()),
                event.getLoggerName(),
                event.getThreadName(),
                truncate(event.getFormattedMessage(), LogRecord.MAX_MESSAGE_LENGTH),
                blankToNull(mdc.get(traceIdKey)),
                blankToNull(mdc.get(spanIdKey)),
                throwable == null ? null : simpleName(throwable.getClassName()),
                throwable == null ? null : stackTraceHead(throwable));
    }

    public static LogLevel level(Level level) {
        return switch (level.toInt()) {
            case Level.ERROR_INT -> LogLevel.ERROR;
            case Level.WARN_INT -> LogLevel.WARN;
            case Level.INFO_INT -> LogLevel.INFO;
            case Level.DEBUG_INT -> LogLevel.DEBUG;
            default -> LogLevel.TRACE;
        };
    }

    static String stackTraceHead(IThrowableProxy throwable) {
        StringBuilder head = new StringBuilder();
        head.append(throwable.getClassName());
        if (throwable.getMessage() != null) {
            head.append(": ").append(throwable.getMessage());
        }
        int lines = 1;
        StackTraceElementProxy[] frames = throwable.getStackTraceElementProxyArray();
        for (int i = 0; i < frames.length && lines < LogRecord.MAX_STACK_TRACE_LINES; i++, lines++) {
            head.append("\n\tat ").append(frames[i].getStackTraceElement());
        }
        IThrowableProxy cause = throwable.getCause();
        if (cause != null && lines < LogRecord.MAX_STACK_TRACE_LINES) {
            head.append("\nCaused by: ").append(cause.getClassName());
            if (cause.getMessage() != null) {
                head.append(": ").append(cause.getMessage());
            }
        }
        return head.toString();
    }

    private static String simpleName(String className) {
        int separator = Math.max(className.lastIndexOf('.'), className.lastIndexOf('$'));
        return separator < 0 ? className : className.substring(separator + 1);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String truncate(@Nullable String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }
}

package in.codefarm.optic.collect.log;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import in.codefarm.optic.collect.buffer.LogSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.model.LogLevel;
import java.util.List;

/**
 * Logback appender feeding Optic (LLD §8.4). Allocation-light: filter, map, offer, return. It never logs itself and
 * ignores Optic's own loggers so it cannot feed back into itself.
 */
public final class OpticLogbackAppender extends AppenderBase<ILoggingEvent> {

    public static final String NAME = "OPTIC";
    /** Optic's library packages only; applications that happen to live under in.codefarm.optic are still captured. */
    static final List<String> OPTIC_LOGGER_PREFIXES = List.of(
            "in.codefarm.optic.api.",
            "in.codefarm.optic.autoconfigure.",
            "in.codefarm.optic.collect.",
            "in.codefarm.optic.histogram.",
            "in.codefarm.optic.instance.",
            "in.codefarm.optic.model.",
            "in.codefarm.optic.query.",
            "in.codefarm.optic.store.",
            "in.codefarm.optic.ui.");

    private final SignalBuffer buffer;
    private final LogEventMapper mapper;
    private final LogLevel minLevel;

    public OpticLogbackAppender(SignalBuffer buffer, LogEventMapper mapper, LogLevel minLevel) {
        this.buffer = buffer;
        this.mapper = mapper;
        this.minLevel = minLevel;
        setName(NAME);
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (!LogEventMapper.level(event.getLevel()).isAtLeast(minLevel) || isOpticLogger(event.getLoggerName())) {
            return;
        }
        try {
            buffer.offer(new LogSignal(mapper.map(event)));
        } catch (RuntimeException e) {
            // Boundary: logging must never fail because of Optic, and the appender must not log.
        }
    }

    static boolean isOpticLogger(String loggerName) {
        for (String prefix : OPTIC_LOGGER_PREFIXES) {
            if (loggerName.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }
}

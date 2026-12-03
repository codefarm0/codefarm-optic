package in.codefarm.optic.query;

import java.time.Duration;
import java.time.Instant;

/**
 * Link to a stored trace.
 *
 * @param traceId trace id
 * @param start trace start
 * @param duration trace duration
 * @param error whether the trace contains an error
 */
public record TraceRef(String traceId, Instant start, Duration duration, boolean error) {}

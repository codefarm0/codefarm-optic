package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.EndpointKey;
import org.jspecify.annotations.Nullable;

/** One finished HTTP server request. */
public record HttpSignal(
        EndpointKey endpoint,
        long durationNanos,
        int status,
        @Nullable String exceptionType,
        long epochMillis) implements Signal {}

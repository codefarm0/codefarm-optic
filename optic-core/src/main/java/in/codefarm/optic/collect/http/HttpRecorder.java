package in.codefarm.optic.collect.http;

import in.codefarm.optic.collect.buffer.HttpSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.model.EndpointKey;
import org.jspecify.annotations.Nullable;

/**
 * Turns one finished HTTP server request into an {@link HttpSignal} (LLD §8.2). Kept free of web types so that any
 * web stack adapter (Spring MVC today) can call it. Cost on the request path: one record and one non-blocking offer.
 */
public final class HttpRecorder {

    private final SignalBuffer buffer;

    public HttpRecorder(SignalBuffer buffer) {
        this.buffer = buffer;
    }

    /**
     * @param method HTTP method
     * @param route matched path pattern; {@code null} when no handler matched (never pass a raw URI)
     * @param status response status, or {@code 0} if unknown
     * @param error exception that escaped the request, if any
     * @param durationNanos request duration
     */
    public void record(
            String method, @Nullable String route, int status, @Nullable Throwable error, long durationNanos) {
        var endpoint = new EndpointKey(method, route == null || route.isBlank() ? EndpointKey.UNMAPPED_ROUTE : route);
        buffer.offer(new HttpSignal(
                endpoint,
                durationNanos,
                effectiveStatus(status, error),
                error == null ? null : error.getClass().getSimpleName(),
                System.currentTimeMillis()));
    }

    static int effectiveStatus(int status, @Nullable Throwable error) {
        int known = status <= 0 ? 200 : status;
        return error != null && known < 400 ? 500 : known;
    }
}

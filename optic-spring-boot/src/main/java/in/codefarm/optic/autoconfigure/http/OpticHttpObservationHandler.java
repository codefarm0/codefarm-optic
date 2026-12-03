package in.codefarm.optic.autoconfigure.http;

import in.codefarm.optic.collect.http.HttpRecorder;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.web.servlet.DispatcherServlet;

/** Records every Spring MVC {@code http.server.requests} observation into Optic (LLD §8.2). */
public final class OpticHttpObservationHandler implements ObservationHandler<ServerRequestObservationContext> {

    private final HttpRecorder recorder;

    public OpticHttpObservationHandler(HttpRecorder recorder) {
        this.recorder = recorder;
    }

    @Override
    public void onStart(ServerRequestObservationContext context) {
        context.put(StartTime.class, new StartTime(System.nanoTime()));
    }

    @Override
    public void onStop(ServerRequestObservationContext context) {
        StartTime start = context.get(StartTime.class);
        if (start == null) {
            return;
        }
        HttpServletResponse response = context.getResponse();
        recorder.record(
                context.getCarrier().getMethod(),
                context.getPathPattern(),
                response == null ? 0 : response.getStatus(),
                errorOf(context),
                System.nanoTime() - start.nanos());
    }

    /**
     * The observation only carries exceptions that escaped the request. Exceptions mapped to a response by an
     * {@code @ExceptionHandler} are exposed by the DispatcherServlet as a request attribute instead.
     */
    private static @Nullable Throwable errorOf(ServerRequestObservationContext context) {
        Throwable error = context.getError();
        if (error != null) {
            return error;
        }
        return context.getCarrier().getAttribute(DispatcherServlet.EXCEPTION_ATTRIBUTE) instanceof Throwable handled
                ? handled
                : null;
    }

    @Override
    public boolean supportsContext(Observation.Context context) {
        return context instanceof ServerRequestObservationContext;
    }

    private record StartTime(long nanos) {}
}

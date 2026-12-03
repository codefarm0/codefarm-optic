package in.codefarm.optic.autoconfigure.http;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.HttpSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.http.HttpRecorder;
import io.micrometer.observation.Observation;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class OpticHttpObservationHandlerTest {

    private final SignalBuffer buffer = new SignalBuffer(10, 1, 1);
    private final OpticHttpObservationHandler handler = new OpticHttpObservationHandler(new HttpRecorder(buffer));

    @Test
    void mapsRouteMethodStatusAndException() {
        var response = new MockHttpServletResponse();
        response.setStatus(504);
        var context =
                new ServerRequestObservationContext(new MockHttpServletRequest("POST", "/api/payments"), response);
        context.setPathPattern("/api/payments");
        context.setError(new IllegalStateException("timeout"));

        handler.onStart(context);
        handler.onStop(context);

        HttpSignal signal = drained().getFirst();
        assertThat(signal.endpoint().label()).isEqualTo("POST /api/payments");
        assertThat(signal.status()).isEqualTo(504);
        assertThat(signal.exceptionType()).isEqualTo("IllegalStateException");
        assertThat(signal.durationNanos()).isNotNegative();
    }

    @Test
    void recordsExceptionHandledByExceptionHandler() {
        var request = new MockHttpServletRequest("POST", "/api/payments");
        request.setAttribute(
                org.springframework.web.servlet.DispatcherServlet.EXCEPTION_ATTRIBUTE,
                new IllegalStateException("mapped to 504"));
        var response = new MockHttpServletResponse();
        response.setStatus(504);
        var context = new ServerRequestObservationContext(request, response);
        context.setPathPattern("/api/payments");

        handler.onStart(context);
        handler.onStop(context);

        HttpSignal signal = drained().getFirst();
        assertThat(signal.status()).isEqualTo(504);
        assertThat(signal.exceptionType()).isEqualTo("IllegalStateException");
    }

    @Test
    void ignoresStopWithoutStart() {
        var context = new ServerRequestObservationContext(
                new MockHttpServletRequest("GET", "/x"), new MockHttpServletResponse());

        handler.onStop(context);

        assertThat(drained()).isEmpty();
    }

    @Test
    void supportsOnlyServerRequestContexts() {
        assertThat(handler.supportsContext(new Observation.Context())).isFalse();
    }

    @Test
    void predicateExcludesOpticAndActuatorPaths() {
        var predicate = new OpticObservationPredicate(List.of("/optic", "/actuator"));

        assertThat(Set.of("/optic", "/optic/logs", "/actuator/health"))
                .allSatisfy(path -> assertThat(predicate.test("http.server.requests", context(path, "")))
                        .isFalse());
        assertThat(predicate.test("http.server.requests", context("/api/orders", "")))
                .isTrue();
        assertThat(predicate.test("http.server.requests", context("/opticians", "")))
                .isTrue();
        assertThat(predicate.test("http.server.requests", context("/shop/optic", "/shop")))
                .isFalse();
        assertThat(predicate.test("anything", new Observation.Context())).isTrue();
    }

    private static ServerRequestObservationContext context(String uri, String contextPath) {
        var request = new MockHttpServletRequest("GET", uri);
        request.setContextPath(contextPath);
        return new ServerRequestObservationContext(request, new MockHttpServletResponse());
    }

    private List<HttpSignal> drained() {
        List<HttpSignal> signals = new ArrayList<>();
        buffer.drainHttp(signals, 10);
        return signals;
    }
}

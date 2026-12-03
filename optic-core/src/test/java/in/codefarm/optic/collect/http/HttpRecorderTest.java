package in.codefarm.optic.collect.http;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.HttpSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.model.EndpointKey;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class HttpRecorderTest {

    private final SignalBuffer buffer = new SignalBuffer(10, 1, 1);
    private final HttpRecorder recorder = new HttpRecorder(buffer);

    @Test
    void recordsRouteStatusAndDuration() {
        recorder.record("GET", "/api/orders/{id}", 200, null, 5_000_000);

        HttpSignal signal = single();
        assertThat(signal.endpoint()).isEqualTo(new EndpointKey("GET", "/api/orders/{id}"));
        assertThat(signal.status()).isEqualTo(200);
        assertThat(signal.durationNanos()).isEqualTo(5_000_000);
        assertThat(signal.exceptionType()).isNull();
    }

    @Test
    void usesUnmappedRouteInsteadOfRawUri() {
        recorder.record("GET", null, 404, null, 1);

        assertThat(single().endpoint().route()).isEqualTo(EndpointKey.UNMAPPED_ROUTE);
    }

    @Test
    void unhandledExceptionWithSuccessStatusCountsAsServerError() {
        recorder.record("POST", "/api/payments", 200, new IllegalStateException("boom"), 1);

        HttpSignal signal = single();
        assertThat(signal.status()).isEqualTo(500);
        assertThat(signal.exceptionType()).isEqualTo("IllegalStateException");
    }

    @Test
    void keepsErrorStatusSetByExceptionHandler() {
        assertThat(HttpRecorder.effectiveStatus(404, new RuntimeException())).isEqualTo(404);
        assertThat(HttpRecorder.effectiveStatus(0, null)).isEqualTo(200);
    }

    private HttpSignal single() {
        List<HttpSignal> drained = new ArrayList<>();
        buffer.drainHttp(drained, 10);
        assertThat(drained).hasSize(1);
        return drained.getFirst();
    }
}

package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceView;
import in.codefarm.optic.query.WaterfallSpan;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RequestPathTest {

    @LocalServerPort
    int port;

    @Autowired
    TraceQuery traces;

    @Autowired
    SignalFlusher flusher;

    @Test
    void orderRequestShowsEveryComponentInCallOrder() {
        TraceView trace = placeOrder("p-100", "01");

        List<WaterfallSpan> spans = trace.spans();
        assertThat(spans)
                .extracting(WaterfallSpan::name)
                .containsExactly(
                        "http post /api/orders",
                        "OrderController.place",
                        "OrderService.place",
                        "ProductCatalog.find",
                        "RemotePayments.charge");
        assertThat(spans).extracting(WaterfallSpan::depth).containsExactly(0, 1, 2, 3, 3);
        assertThat(spans.get(1).attributes()).containsEntry("optic.component", "controller");
        assertThat(spans.get(3).attributes()).containsEntry("optic.component", "component");
    }

    @Test
    void failedStepsCarryTheException() {
        TraceView trace = placeOrder("no-such-product", "01");

        assertThat(trace.spans())
                .filteredOn(span -> span.name().equals("OrderController.place"))
                .singleElement()
                .satisfies(span -> {
                    assertThat(span.error()).isTrue();
                    assertThat(span.errorType()).isEqualTo("IllegalArgumentException");
                });
        assertThat(trace.spans())
                .filteredOn(span -> span.name().equals("ProductCatalog.find"))
                .singleElement()
                .matches(span -> !span.error());
    }

    @Test
    void requestsTheCallerDidNotSampleAreNotStored() {
        String traceId = newTraceId();
        send("p-100", traceId, "00");
        // A later sampled request proves that the pipeline has been flushed past the unsampled one.
        placeOrder("p-100", "01");

        assertThat(traces.detail(traceId)).isEmpty();
    }

    private TraceView placeOrder(String productId, String flags) {
        String traceId = newTraceId();
        send(productId, traceId, flags);
        return await().atMost(Duration.ofSeconds(15))
                .until(
                        () -> {
                            flusher.flush();
                            return traces.detail(traceId);
                        },
                        // The HTTP span ends last, so the trace is complete once it is there.
                        found -> found.isPresent()
                                && found.get().spans().getFirst().name().startsWith("http"))
                .orElseThrow();
    }

    private void send(String productId, String traceId, String flags) {
        RestClient.create("http://localhost:" + port)
                .post()
                .uri("/api/orders")
                .header("traceparent", "00-" + traceId + "-00f067aa0ba902b7-" + flags)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("channel", "web", "productId", productId, "quantity", 1))
                .exchange((request, response) -> response.getStatusCode());
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}

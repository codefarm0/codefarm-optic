package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.FlowOptions;
import in.codefarm.optic.query.OpenServices;
import in.codefarm.optic.query.PathStep;
import in.codefarm.optic.query.RequestPath;
import in.codefarm.optic.query.StepType;
import in.codefarm.optic.query.TraceQuery;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

/** Real HTTP client calls, and the trace id response header. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "optic.traces.response-header=X-Trace-Id")
class NetworkCallPathTest {

    @LocalServerPort
    int port;

    @Autowired
    TraceQuery traces;

    @Autowired
    SignalFlusher flusher;

    @Test
    void callShowsItsTargetAndTheOtherServiceInOneTrace() {
        RequestPath path = pathOf(get("/test/gateway?port=" + port), 6);

        assertThat(path.steps())
                .extracting(PathStep::type)
                .containsExactly(
                        StepType.SERVER,
                        StepType.CONTROLLER,
                        StepType.COMPONENT,
                        StepType.CLIENT,
                        StepType.SERVER,
                        StepType.CONTROLLER);
        assertThat(path.steps().get(3).target()).isEqualTo("localhost");
        assertThat(path.statusCode()).isEqualTo("200");
        assertThat(path.waiting()).isPositive();
        assertThat(path.flow(new FlowOptions(1400, OpenServices.automatic(), false))
                        .boxes())
                .hasSize(2);
    }

    @Test
    void refusedCallThatIsHandledDoesNotFailTheRequest() {
        // Port 1 is reserved and has no listener.
        RequestPath path = pathOf(get("/test/gateway?port=1"), 4);

        PathStep call = path.steps().get(3);
        assertThat(call.target()).isEqualTo("localhost");
        assertThat(call.failure()).isNotNull();
        assertThat(call.failure().origin()).isTrue();
        assertThat(path.steps().get(2).failure()).isNotNull();
        assertThat(path.steps().get(2).failure().handled()).isTrue();
        assertThat(path.roots().getFirst().isFailed()).isFalse();
    }

    @Test
    void headerIsOnErrorResponsesToo() {
        for (String url : new String[] {"/api/orders/unknown", "/test/broken", "/no-such-page"}) {
            ResponseEntity<Void> response = get(url);
            assertThat(response.getStatusCode().isError()).as(url).isTrue();
            assertThat(response.getHeaders().getFirst("X-Trace-Id")).as(url).matches("[0-9a-f]{32}");
        }
    }

    @Test
    void opticPagesHaveNoTraceIdBecauseTheyAreNotTraced() {
        assertThat(get("/optic").getHeaders().getFirst("X-Trace-Id")).isNull();
    }

    @Test
    void callersTraceIdAndSamplingDecisionAreFollowed() {
        String skipped = "1".repeat(31) + "a";
        String recorded = "1".repeat(31) + "b";

        assertThat(get("/api/products", "00-" + skipped + "-00f067aa0ba902b7-00")
                        .getHeaders()
                        .getFirst("X-Trace-Id"))
                .isEqualTo(skipped);
        pathOf(get("/api/products", "00-" + recorded + "-00f067aa0ba902b7-01"), 2);

        assertThat(traces.detail(recorded)).isPresent();
        assertThat(traces.detail(skipped)).isEmpty();
    }

    private RequestPath pathOf(ResponseEntity<Void> response, int steps) {
        String traceId = response.getHeaders().getFirst("X-Trace-Id");
        assertThat(traceId).isNotNull();
        return await().atMost(Duration.ofSeconds(15))
                .until(
                        () -> {
                            flusher.flush();
                            return traces.detail(traceId);
                        },
                        found -> found.isPresent() && found.get().spans().size() >= steps)
                .orElseThrow()
                .path();
    }

    private ResponseEntity<Void> get(String url) {
        return get(url, null);
    }

    private ResponseEntity<Void> get(String url, @Nullable String traceparent) {
        return RestClient.builder()
                .defaultStatusHandler(status -> true, (request, response) -> {})
                .build()
                .get()
                .uri("http://localhost:" + port + url)
                .headers(headers -> {
                    if (traceparent != null) {
                        headers.set("traceparent", traceparent);
                    }
                })
                .retrieve()
                .toBodilessEntity();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({GatewayController.class, StockClient.class})
    static class GatewayConfiguration {}

    @RestController
    static class GatewayController {
        private final StockClient stock;

        GatewayController(StockClient stock) {
            this.stock = stock;
        }

        @GetMapping("/test/gateway")
        String gateway(@RequestParam("port") int target) {
            try {
                return stock.fetch(target);
            } catch (ResourceAccessException e) {
                return "unavailable";
            }
        }

        @GetMapping("/test/stock")
        String stock() {
            return "5";
        }

        @GetMapping("/test/broken")
        String broken() {
            throw new IllegalStateException("broken on purpose");
        }
    }

    @Component
    static class StockClient {
        private final RestClient client;

        StockClient(ObservationRegistry observations) {
            // What Boot's RestClient.Builder does; the sample app has no HTTP client starter.
            this.client = RestClient.builder().observationRegistry(observations).build();
        }

        String fetch(int port) {
            return client.get()
                    .uri("http://localhost:" + port + "/test/stock")
                    .retrieve()
                    .body(String.class);
        }
    }
}

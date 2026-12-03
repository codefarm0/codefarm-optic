package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import in.codefarm.optic.query.TraceCriteria;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceRow;
import in.codefarm.optic.query.TraceView;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TraceCollectionTest {

    @LocalServerPort
    int port;

    @Autowired
    TraceQuery traces;

    @Autowired
    SignalFlusher flusher;

    @Test
    void slowPaymentRequestIsVisibleAsTraceWithSpans() {
        RestClient client = RestClient.create("http://localhost:" + port);
        client.post()
                .uri("/api/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderId", "o-1", "amount", 42))
                .exchange((request, response) -> response.getStatusCode());
        client.get().uri("/optic").exchange((request, response) -> response.getStatusCode());

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            flusher.flush();
            List<TraceRow> rows = traces.search(new TraceCriteria(
                    TimeRange.ending(Instant.now(), RangePreset.M5),
                    InstanceScope.all(),
                    "/api/payments",
                    null,
                    false,
                    10));
            assertThat(rows).isNotEmpty();
            TraceRow payment = rows.getFirst();
            assertThat(payment.duration()).isGreaterThanOrEqualTo(Duration.ofMillis(50));
            TraceView view = traces.detail(payment.traceId()).orElseThrow();
            assertThat(view.spans()).isNotEmpty();
        });
        List<String> routes = traces.routes(TimeRange.ending(Instant.now(), RangePreset.M5), InstanceScope.all());
        assertThat(routes).noneMatch(route -> route.startsWith("/optic"));
    }
}

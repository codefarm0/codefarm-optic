package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.BusinessCard;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.OverviewQuery;
import in.codefarm.optic.query.OverviewView;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import in.codefarm.optic.query.TraceCriteria;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceRow;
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

/** LLD §14 end-to-end: 200 requests including errors, two flushes, then every signal is visible through queries. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EndToEndTest {

    @LocalServerPort
    int port;

    @Autowired
    OverviewQuery overview;

    @Autowired
    TraceQuery traces;

    @Autowired
    BusinessMetricQuery business;

    @Autowired
    SignalFlusher flusher;

    @Test
    void twoHundredRequestsShowUpAsMetricsTracesLogsAndBusinessMetrics() {
        RestClient client = RestClient.create("http://localhost:" + port);
        for (int i = 0; i < 200; i++) {
            switch (i % 5) {
                case 0 -> client.get().uri("/api/products").retrieve().toBodilessEntity();
                case 1 -> client.get().uri("/api/cart").retrieve().toBodilessEntity();
                case 2 ->
                    client.post()
                            .uri("/api/orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("channel", i % 2 == 0 ? "web" : "app", "productId", "p-100", "quantity", 1))
                            .retrieve()
                            .toBodilessEntity();
                case 3 -> client.get().uri("/api/orders/missing").exchange((req, res) -> res.getStatusCode());
                default ->
                    client.post()
                            .uri("/api/orders")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body(Map.of("channel", "web", "productId", "unknown", "quantity", 1))
                            .exchange((req, res) -> res.getStatusCode());
            }
        }

        flusher.flush();
        flusher.flush();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            flusher.flush();
            TimeRange range = TimeRange.ending(Instant.now(), RangePreset.M5);
            OverviewView view = overview.overview(range, InstanceScope.all());
            assertThat(view.totals().requests()).isGreaterThanOrEqualTo(200);
            assertThat(view.totals().clientErrors()).isGreaterThanOrEqualTo(80);
            assertThat(view.totals().p95()).isPositive();
            assertThat(view.endpointCount()).isGreaterThanOrEqualTo(4);

            List<TraceRow> orderTraces =
                    traces.search(new TraceCriteria(range, InstanceScope.all(), "/api/orders", null, false, 50));
            assertThat(orderTraces)
                    .anySatisfy(row -> assertThat(
                                    traces.detail(row.traceId()).orElseThrow().logs())
                            .isNotEmpty());

            BusinessCard placed = business.list(range, InstanceScope.all()).stream()
                    .filter(card -> card.name().equals("orders.placed"))
                    .findFirst()
                    .orElseThrow();
            assertThat(placed.value()).isGreaterThanOrEqualTo(40);
        });
    }
}

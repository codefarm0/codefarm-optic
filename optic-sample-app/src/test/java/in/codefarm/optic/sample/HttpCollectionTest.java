package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.store.spi.HttpQuery;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.MetricStore;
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
class HttpCollectionTest {

    @LocalServerPort
    int port;

    @Autowired
    MetricStore metricStore;

    @Autowired
    SignalFlusher flusher;

    @Test
    void sampleTrafficProducesHttpBucketsPerRoute() {
        RestClient client = RestClient.create("http://localhost:" + port);
        Map<?, ?> order = client.post()
                .uri("/api/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("channel", "web", "productId", "p-100", "quantity", 2))
                .retrieve()
                .body(Map.class);
        client.get().uri("/api/orders/{id}", order.get("id")).retrieve().toBodilessEntity();
        client.get().uri("/api/orders/missing").exchange((request, response) -> response.getStatusCode());
        client.get().uri("/actuator/health").retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            flusher.flush();
            List<HttpBucket> buckets = metricStore.queryHttp(new HttpQuery(
                    InstanceFilter.all(),
                    Instant.now().minusSeconds(60),
                    Instant.now().plusSeconds(60),
                    null));
            assertThat(buckets)
                    .extracting(bucket -> bucket.endpoint().label())
                    .contains("POST /api/orders", "GET /api/orders/{id}")
                    .noneMatch(label -> label.contains("actuator"));
            long notFound = buckets.stream()
                    .filter(bucket -> bucket.endpoint().label().equals("GET /api/orders/{id}"))
                    .mapToLong(HttpBucket::clientErrors)
                    .sum();
            // The Spring context is shared with other sample tests, so count at least our own 404.
            assertThat(notFound).isPositive();
        });
    }
}

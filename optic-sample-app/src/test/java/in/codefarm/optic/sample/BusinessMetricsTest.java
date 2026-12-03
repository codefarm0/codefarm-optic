package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.BusinessCard;
import in.codefarm.optic.query.BusinessMetricQuery;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TagShare;
import in.codefarm.optic.query.TimeRange;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BusinessMetricsTest {

    @LocalServerPort
    int port;

    @Autowired
    BusinessMetricQuery business;

    @Autowired
    SignalFlusher flusher;

    @Test
    void configAnnotationAndProgrammaticMetricsShowUp() {
        RestClient client = RestClient.create("http://localhost:" + port);
        for (String channel : new String[] {"web", "web", "app"}) {
            client.post()
                    .uri("/api/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("channel", channel, "productId", "p-100", "quantity", 1))
                    .retrieve()
                    .toBodilessEntity();
        }
        client.post()
                .uri("/api/payments")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("orderId", "o-1", "amount", 10))
                .exchange((request, response) -> response.getStatusCode());
        client.get().uri("/api/products").retrieve().toBodilessEntity();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            flusher.flush();
            Map<String, BusinessCard> cards =
                    business.list(TimeRange.ending(Instant.now(), RangePreset.M5), InstanceScope.all()).stream()
                            .collect(Collectors.toMap(BusinessCard::name, Function.identity()));
            assertThat(cards).containsKeys("orders.placed", "payment.duration", "catalog.views", "orders.recent");
            assertThat(cards.get("orders.placed").value()).isGreaterThanOrEqualTo(3);
            assertThat(cards.get("orders.placed").breakdown())
                    .extracting(TagShare::value)
                    .contains("web", "app");
            assertThat(cards.get("payment.duration").p95()).isNotNull().isPositive();
            assertThat(cards.get("orders.recent").value()).isGreaterThanOrEqualTo(3);
        });
    }
}

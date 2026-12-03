package in.codefarm.optic.sample.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.EndpointRow;
import in.codefarm.optic.query.EndpointSort;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("demo")
class DemoLoadTest {

    @LocalServerPort
    int port;

    @Autowired
    EndpointQuery endpoints;

    @Autowired
    SignalFlusher flusher;

    @Test
    void loadEndpointDrivesTrafficIncludingErrorsAndStops() {
        RestClient client = RestClient.create("http://localhost:" + port);
        Map<?, ?> started = client.get()
                .uri("/demo/load?rps=40&errorRate=0.2&seconds=30")
                .retrieve()
                .body(Map.class);
        assertThat(started.get("running")).isEqualTo(true);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            flusher.flush();
            List<EndpointRow> rows = endpoints.list(
                    TimeRange.ending(Instant.now(), RangePreset.M5), InstanceScope.all(), EndpointSort.REQUESTS);
            assertThat(rows).extracting(row -> row.endpoint().label()).contains("GET /demo/fail", "GET /api/products");
            assertThat(rows.stream().mapToLong(EndpointRow::serverErrors).sum()).isPositive();
        });

        Map<?, ?> stopped = client.get().uri("/demo/load/stop").retrieve().body(Map.class);
        assertThat(stopped.get("running")).isEqualTo(false);
    }

    @Test
    void rejectsInvalidSettings() {
        int status = RestClient.create("http://localhost:" + port)
                .get()
                .uri("/demo/load?rps=100000")
                .exchange((request, response) -> response.getStatusCode().value());
        assertThat(status).isEqualTo(400);
    }
}

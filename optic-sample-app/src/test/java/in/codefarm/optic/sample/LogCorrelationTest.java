package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.LogLine;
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogCorrelationTest {

    @LocalServerPort
    int port;

    @Autowired
    TraceQuery traces;

    @Autowired
    SignalFlusher flusher;

    @Test
    void traceDetailShowsTheLogLinesOfThatRequest() {
        RestClient.create("http://localhost:" + port)
                .post()
                .uri("/api/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("channel", "web", "productId", "p-300", "quantity", 3))
                .retrieve()
                .toBodilessEntity();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            flusher.flush();
            List<TraceRow> rows = traces.search(new TraceCriteria(
                    TimeRange.ending(Instant.now(), RangePreset.M5),
                    InstanceScope.all(),
                    "/api/orders",
                    null,
                    false,
                    10));
            assertThat(rows).isNotEmpty();
            List<LogLine> logs =
                    traces.detail(rows.getFirst().traceId()).orElseThrow().logs();
            assertThat(logs)
                    .extracting(LogLine::message)
                    .anyMatch(message -> message.startsWith("Placed order") && message.contains("x USB-C dock"));
            assertThat(logs).allMatch(line -> rows.getFirst().traceId().equals(line.traceId()));
        });
    }
}

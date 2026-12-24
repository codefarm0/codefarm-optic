package in.codefarm.optic.autoconfigure.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.HttpSignal;
import in.codefarm.optic.collect.buffer.SignalBuffer;
import in.codefarm.optic.collect.buffer.SignalFlusher;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.query.EndpointQuery;
import in.codefarm.optic.query.EndpointRow;
import in.codefarm.optic.query.EndpointSort;
import in.codefarm.optic.query.InstanceScope;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.TimeRange;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/** Two real applications in one JVM: one keeps the data, the other sends to it. */
@SpringBootTest(
        classes = OpticIngestTest.ReceiverApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.application.name=orders", "optic.flush-interval=10m"})
class SendToReceiverTest {

    private static final EndpointKey ITEMS = new EndpointKey("GET", "/api/items");

    @LocalServerPort
    int port;

    @Autowired
    SignalFlusher receiver;

    @Autowired
    EndpointQuery endpoints;

    @Test
    void anotherServiceAppearsAndItsLastRequestsArriveOnShutdown() {
        try (var sender = new SpringApplicationBuilder(OpticIngestTest.ReceiverApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                        "--spring.application.name=payments",
                        "--optic.flush-interval=10m",
                        "--optic.url=http://localhost:" + port + "/optic")) {
            sender.getBean(SignalBuffer.class)
                    .offer(new HttpSignal(ITEMS, 5_000_000, 200, null, System.currentTimeMillis()));
        }
        receiver.flush();

        var range = TimeRange.ending(Instant.now().plusSeconds(1), RangePreset.M5);
        assertThat(endpoints.list(range, InstanceScope.ofService("payments"), EndpointSort.REQUESTS))
                .singleElement()
                .extracting(EndpointRow::endpoint, EndpointRow::requests)
                .containsExactly(ITEMS, 1L);
    }
}

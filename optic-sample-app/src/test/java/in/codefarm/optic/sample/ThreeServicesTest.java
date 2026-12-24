package in.codefarm.optic.sample;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import in.codefarm.optic.query.FlowDiagram;
import in.codefarm.optic.query.FlowOptions;
import in.codefarm.optic.query.InstanceQuery;
import in.codefarm.optic.query.OpenServices;
import in.codefarm.optic.query.RangePreset;
import in.codefarm.optic.query.ServiceMap;
import in.codefarm.optic.query.ServiceMapQuery;
import in.codefarm.optic.query.TimeRange;
import in.codefarm.optic.query.TraceQuery;
import in.codefarm.optic.query.TraceView;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.client.RestClient;

/** The three-service demo: orders calls payments, which calls ledger; all data ends up at orders (LLD §20.10). */
class ThreeServicesTest {

    private static final Duration PATIENCE = Duration.ofSeconds(20);

    private final int ordersPort = freePort();
    private final int paymentsPort = freePort();
    private final int ledgerPort = freePort();
    private final List<ConfigurableApplicationContext> running = new ArrayList<>();

    @AfterEach
    void stopAll() {
        running.reversed().forEach(ConfigurableApplicationContext::close);
    }

    @Test
    void oneRequestThroughThreeServicesIsOneDiagramAlsoAfterTheReceiverRestarted() {
        // The receiver comes last, so both senders have to wait for it.
        start("ledger", ledgerPort);
        start("payments", paymentsPort);
        ConfigurableApplicationContext orders = start("orders", ordersPort);
        assertThatAnOrderIsOneDiagram(orders);

        orders.close();
        running.remove(orders);
        orders = start("orders", ordersPort);
        assertThatAnOrderIsOneDiagram(orders);

        assertThat(orders.getBean(InstanceQuery.class).services()).containsExactly("ledger", "orders", "payments");
    }

    private void assertThatAnOrderIsOneDiagram(ConfigurableApplicationContext orders) {
        String traceId = placeOrder();
        TraceQuery traces = orders.getBean(TraceQuery.class);
        TraceView trace = await().atMost(PATIENCE)
                .until(
                        () -> traces.detail(traceId),
                        found -> found.isPresent()
                                && found.get().summary().services().size() == 3
                                && !found.get().incomplete())
                .orElseThrow();
        assertThat(trace.summary().rootName()).isEqualTo("http post /api/orders");
        assertThat(trace.path().roots()).hasSize(1);
        assertThat(trace.path()
                        .flow(new FlowOptions(1400, OpenServices.automatic(), false))
                        .boxes())
                .extracting(FlowDiagram.Box::name)
                .containsExactly("orders", "payments", "ledger");
        assertThatTheMapConnects(orders);
    }

    /** Services report at different times, so the last call may be counted a little later than it is shown. */
    private static void assertThatTheMapConnects(ConfigurableApplicationContext orders) {
        ServiceMapQuery query = orders.getBean(ServiceMapQuery.class);
        ServiceMap map = await().atMost(PATIENCE)
                .until(
                        () -> query.map(TimeRange.ending(Instant.now().plusSeconds(1), RangePreset.M5)),
                        found -> found.connections().size() >= 2);
        assertThat(map.between("orders", "payments")).isPresent();
        assertThat(map.between("payments", "ledger")).isPresent();
        assertThat(map.connections()).hasSize(2);
    }

    private String placeOrder() {
        String traceId = RestClient.create("http://localhost:" + ordersPort)
                .post()
                .uri("/api/orders")
                .body(Map.of("channel", "web", "productId", "p-100", "quantity", 1))
                .retrieve()
                .toBodilessEntity()
                .getHeaders()
                .getFirst("X-Trace-Id");
        assertThat(traceId).isNotNull();
        return traceId;
    }

    private ConfigurableApplicationContext start(String profile, int port) {
        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=" + port,
                "--optic.flush-interval=200ms",
                "--optic.traces.response-header=X-Trace-Id",
                "--sample.payment-timeout-rate=0"));
        switch (profile) {
            case "orders" -> arguments.add("--sample.payments-url=http://localhost:" + paymentsPort);
            case "payments" -> arguments.add("--sample.ledger-url=http://localhost:" + ledgerPort);
            default -> {}
        }
        if (!profile.equals("orders")) {
            arguments.add("--optic.url=http://localhost:" + ordersPort + "/optic");
        }
        ConfigurableApplicationContext context = new SpringApplicationBuilder(OpticSampleApplication.class)
                .profiles(profile)
                .run(arguments.toArray(String[]::new));
        running.add(context);
        return context;
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

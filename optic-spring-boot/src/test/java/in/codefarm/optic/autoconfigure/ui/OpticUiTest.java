package in.codefarm.optic.autoconfigure.ui;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import in.codefarm.optic.histogram.LatencyHistogram;
import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.EndpointKey;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.store.spi.MetricStore;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

class OpticUiTest {

    @Nested
    @SpringBootTest(classes = UiTestApplication.class, properties = "spring.application.name=shop")
    @AutoConfigureMockMvc
    class WithEmptyStores {

        @Autowired
        MockMvc mvc;

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "/optic",
                    "/optic/",
                    "/optic/endpoints",
                    "/optic/endpoints?sort=p95&range=1h",
                    "/optic/endpoints/detail?method=GET&route=/api/orders",
                    "/optic/fragments/overview-kpis",
                    "/optic/fragments/overview-errors",
                    "/optic/fragments/overview-tables",
                    "/optic/fragments/endpoints",
                    "/optic/traces",
                    "/optic/traces?route=/api/orders&minMs=100&errors=true",
                    "/optic/fragments/traces",
                    "/optic/logs",
                    "/optic/logs?level=WARN&q=payment&traceId=abc",
                    "/optic/logs?before=2026-01-01T10:00:00Z",
                    "/optic/logs?level=bogus&before=not-a-time",
                    "/optic/fragments/logs",
                    "/optic/business",
                    "/optic/business?metric=unknown",
                    "/optic/fragments/business",
                    "/optic/api/series?metric=business&name=orders.placed",
                    "/optic/instances",
                    "/optic/fragments/instances",
                    "/optic/config"
                })
        void everyRouteRenders(String url) throws Exception {
            mvc.perform(get(url)).andExpect(status().isOk());
        }

        @Test
        void endpointDetailAcceptsRouteTemplates() throws Exception {
            mvc.perform(get("/optic/endpoints/detail").param("method", "GET").param("route", "/api/orders/{id}"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("GET /api/orders/{id}")));
        }

        @Test
        void overviewShowsEmptyStateAndBranding() throws Exception {
            mvc.perform(get("/optic"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("No requests yet")))
                    .andExpect(content().string(containsString("Trace it. Fix it. Ship it.")))
                    .andExpect(content().string(containsString("https://codefarm.in")))
                    .andExpect(content().string(containsString("/optic/assets/js/htmx.min.js?v=")));
        }

        @Test
        void logsPageShowsCapturedLinesLinkedToTraces() throws Exception {
            org.slf4j.LoggerFactory.getLogger("com.shop.OrderService").warn("Payment attempt timed out");
            flusher.flush();

            mvc.perform(get("/optic/logs").param("q", "attempt timed"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Payment attempt timed out")));
        }

        @Autowired
        in.codefarm.optic.collect.buffer.SignalFlusher flusher;

        @Autowired
        in.codefarm.optic.api.OpticMetrics opticMetrics;

        @Test
        void businessPageShowsOpticMetricsCards() throws Exception {
            opticMetrics.counter("signups.completed", "plan", "pro").increment(3);
            flusher.flush();

            mvc.perform(get("/optic/business"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("signups.completed")))
                    .andExpect(content().string(containsString("plan pro")));
            mvc.perform(get("/optic")).andExpect(content().string(containsString("signups.completed")));
        }

        @Test
        void unknownTraceRendersNotFoundPage() throws Exception {
            mvc.perform(get("/optic/traces/0123456789abcdef"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().string(containsString("Trace not found")));
        }

        @Test
        void missingTraceNamesBothCauses() throws Exception {
            mvc.perform(get("/optic/traces/" + "ab".repeat(16)))
                    .andExpect(status().isNotFound())
                    .andExpect(content().string(containsString("never sampled")))
                    .andExpect(content().string(containsString("removed to make room")))
                    .andExpect(content().string(containsString("traceId=" + "ab".repeat(16))));
        }

        @Test
        void traceSearchTrimsAndOpensTheTrace() throws Exception {
            mvc.perform(get("/optic/traces").param("traceId", "  " + "AB".repeat(16) + " "))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/optic/traces/" + "ab".repeat(16) + "?range=15m"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"abc", "zz", "https://evil.example/", "<script>"})
        void traceSearchRejectsAnythingElse(String input) throws Exception {
            mvc.perform(get("/optic/traces").param("traceId", input))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Not a trace ID")))
                    .andExpect(content().string(not(containsString("<script>"))));
        }

        @Test
        void configPageListsFeaturesAndSettings() throws Exception {
            mvc.perform(get("/optic/config"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("optic.metrics.max-series")))
                    .andExpect(content().string(containsString("Spring MVC server observations")));
        }

        @Test
        void instancesPageShowsLocalInstance() throws Exception {
            flusher.flush();

            mvc.perform(get("/optic/instances"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("shop@")));
        }

        @Test
        void seriesApiReturnsAlignedJson() throws Exception {
            mvc.perform(get("/optic/api/series?metric=latency&range=5m"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.unit").value("ms"))
                    .andExpect(jsonPath("$.timestamps.length()").value(30))
                    .andExpect(jsonPath("$.series[1].label").value("p95"));
        }

        @Test
        void seriesApiRejectsUnknownMetric() throws Exception {
            mvc.perform(get("/optic/api/series?metric=bogus")).andExpect(status().isBadRequest());
        }

        @ParameterizedTest
        @ValueSource(
                strings = {
                    "css/optic.css",
                    "js/htmx.min.js",
                    "js/uplot.min.js",
                    "js/optic.js",
                    "fonts/inter-latin.woff2"
                })
        void servesVendoredAssets(String asset) throws Exception {
            mvc.perform(get("/optic/assets/" + asset)).andExpect(status().isOk());
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class)
    @AutoConfigureMockMvc
    class WithTraffic {

        @Autowired
        MockMvc mvc;

        @Autowired
        MetricStore metricStore;

        @Autowired
        InstanceIdentity identity;

        @Test
        void overviewAndEndpointsShowRecordedRoutes() throws Exception {
            var recorder = new LatencyHistogram.Recorder();
            recorder.recordMicros(120_000);
            recorder.recordMicros(80_000);
            Instant start = Instant.now().truncatedTo(ChronoUnit.MINUTES);
            metricStore.writeHttp(List.of(new HttpBucket(
                    identity.current(),
                    new EndpointKey("POST", "/api/payments"),
                    start,
                    2,
                    0,
                    1,
                    Map.of("PaymentTimeoutException", 1L),
                    recorder.snapshot())));

            mvc.perform(get("/optic"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("/api/payments")))
                    .andExpect(content().string(containsString("PaymentTimeoutException")));
            mvc.perform(get("/optic/endpoints")).andExpect(content().string(containsString("/api/payments")));
            mvc.perform(get("/optic/endpoints/detail").param("method", "POST").param("route", "/api/payments"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("PaymentTimeoutException")));
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class)
    @AutoConfigureMockMvc
    class WithTrace {

        @Autowired
        MockMvc mvc;

        @Autowired
        in.codefarm.optic.store.spi.TraceStore traceStore;

        @Autowired
        InstanceIdentity identity;

        @Test
        void traceDetailShowsWaterfallPanelAndSpanFragment() throws Exception {
            Instant start = Instant.now();
            traceStore.write(List.of(
                    spanRecord("root", null, "http post /api/payments", start, 900, false),
                    spanRecord("child", "root", "PaymentClient.charge", start.plusMillis(50), 800, true)));

            mvc.perform(get("/optic/traces"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("http post /api/payments")));
            mvc.perform(get("/optic/traces/aaaabbbbccccdddd?view=waterfall"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("PaymentClient.charge")))
                    .andExpect(content().string(containsString("PaymentTimeoutException")))
                    .andExpect(content().string(containsString("left:5.56%;width:88.89%")));
            mvc.perform(get("/optic/fragments/span")
                            .param("traceId", "aaaabbbbccccdddd")
                            .param("spanId", "root"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Selected span")));
            mvc.perform(get("/optic/fragments/span")
                            .param("traceId", "aaaabbbbccccdddd")
                            .param("spanId", "nope"))
                    .andExpect(status().isNotFound());
        }

        private in.codefarm.optic.model.SpanRecord spanRecord(
                String id, String parent, String name, Instant start, long millis, boolean error) {
            return new in.codefarm.optic.model.SpanRecord(
                    "aaaabbbbccccdddd",
                    id,
                    parent,
                    name,
                    parent == null
                            ? in.codefarm.optic.model.SpanKind.SERVER
                            : in.codefarm.optic.model.SpanKind.INTERNAL,
                    identity.current(),
                    start,
                    java.time.Duration.ofMillis(millis),
                    error ? in.codefarm.optic.model.SpanStatus.ERROR : in.codefarm.optic.model.SpanStatus.OK,
                    error ? "PaymentTimeoutException" : null,
                    error ? "gateway timed out" : null,
                    parent == null ? Map.of("http.route", "/api/payments") : Map.of());
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class)
    @AutoConfigureMockMvc
    class LocalhostAccess {

        @Autowired
        MockMvc mvc;

        @Test
        void allowsLoopbackClients() throws Exception {
            mvc.perform(get("/optic").with(remote("127.0.0.1"))).andExpect(status().isOk());
            mvc.perform(get("/optic").with(remote("0:0:0:0:0:0:0:1"))).andExpect(status().isOk());
        }

        @Test
        void rejectsRemoteClients() throws Exception {
            mvc.perform(get("/optic").with(remote("10.1.2.3"))).andExpect(status().isForbidden());
            mvc.perform(get("/optic/assets/css/optic.css").with(remote("10.1.2.3")))
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class, properties = "optic.ui.access=ANY")
    @AutoConfigureMockMvc
    class AnyAccess {

        @Autowired
        MockMvc mvc;

        @Test
        void allowsRemoteClients() throws Exception {
            mvc.perform(get("/optic").with(remote("10.1.2.3"))).andExpect(status().isOk());
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class, properties = "optic.ui.access=DISABLED")
    @AutoConfigureMockMvc
    class DisabledAccess {

        @Autowired
        MockMvc mvc;

        @Test
        void doesNotRegisterUi() throws Exception {
            mvc.perform(get("/optic")).andExpect(status().isNotFound());
        }
    }

    @Nested
    @SpringBootTest(classes = UiTestApplication.class, properties = "optic.ui.path=/ops/optic")
    @AutoConfigureMockMvc
    class CustomPath {

        @Autowired
        MockMvc mvc;

        @Test
        void servesUiAndAssetsUnderConfiguredPath() throws Exception {
            mvc.perform(get("/ops/optic"))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("/ops/optic/assets/css/optic.css?v=")));
            mvc.perform(get("/ops/optic/assets/js/optic.js")).andExpect(status().isOk());
            mvc.perform(get("/optic")).andExpect(status().isNotFound());
        }
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor remote(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }
}

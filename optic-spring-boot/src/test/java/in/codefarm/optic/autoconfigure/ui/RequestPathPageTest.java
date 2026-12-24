package in.codefarm.optic.autoconfigure.ui;

import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.instance.InstanceIdentity;
import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.spi.TraceStore;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** The three views of a trace (LLD §19.7). */
@SpringBootTest(classes = UiTestApplication.class, properties = "spring.application.name=shop")
@AutoConfigureMockMvc
class RequestPathPageTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    TraceStore store;

    @Autowired
    InstanceIdentity identity;

    private final List<SpanRecord> spans = new ArrayList<>();
    private final Instant start = Instant.now();
    private String traceId = "";

    @ParameterizedTest
    @ValueSource(strings = {"", "flow", "steps", "waterfall", "bogus"})
    void everyViewRendersEveryKindOfTrace(String view) throws Exception {
        for (Runnable trace : List.<Runnable>of(
                this::networkTrace, this::failedTrace, this::handledTrace, this::repeatedTrace, this::plainTrace)) {
            spans.clear();
            trace.run();
            String page = page("?view=" + view);
            assertThat(page).contains("Request path", "http get /cart").doesNotContain(" th:");
        }
    }

    @Test
    void withoutAViewThePageHoldsFlowAndStepsButNoWaterfall() throws Exception {
        networkTrace();

        assertThat(page("")).contains("class=\"flow\"", "class=\"path-tree\"").doesNotContain("class=\"span-row\"");
        assertThat(page("?view=flow")).contains("class=\"flow\"").doesNotContain("class=\"path-tree\"");
        assertThat(page("?view=steps")).contains("class=\"path-tree\"").doesNotContain("class=\"flow\"");
        assertThat(page("?view=waterfall"))
                .contains("class=\"span-row\"")
                .doesNotContain("class=\"flow\"", "class=\"path-tree\"");
    }

    @Test
    void networkCallsAreNamedAndTheirTimeIsSplit() throws Exception {
        networkTrace();

        assertThat(page("?view=steps"))
                .contains("Network call", "→ payments.example.com", "Waiting for other services: 80 ms")
                .contains("Inside shop: 120 ms");
        assertThat(page("?view=waterfall")).contains("aria-label=\"Network call\"", "span-bar grow network");
        assertThat(page("?view=flow")).contains("Another service", "No details inside", "wire network");
    }

    @Test
    void failedNetworkCallIsRecognisableWithoutColour() throws Exception {
        failedTrace();

        assertThat(page("?view=steps"))
                .contains("Failed calling <strong>payments.example.com</strong>", ": TimeoutException")
                .contains("Network call", "Failed here", "Passed on");
        assertThat(page("?view=waterfall")).contains("aria-label=\"Failed\"", "aria-label=\"Network call\"");
        assertThat(page("?view=flow")).contains("Call failed", "The request fails with 504 after 200 ms");
    }

    @Test
    void handledFailureSaysSo() throws Exception {
        handledTrace();

        assertThat(page("?view=steps")).contains("The request succeeded.", "Handled by caller");
    }

    @Test
    void repeatedCallsAreOneStepWithTotalsInThePanel() throws Exception {
        repeatedTrace();

        assertThat(page("?view=steps")).contains("×5", "ran 5 times and took 150 ms");
        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=find0&view=steps"))
                .contains("Selected step", "calls", "average", "slowest");
        // The waterfall shows single spans, so its panel does too.
        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=find0&view=waterfall"))
                .contains("Selected span")
                .doesNotContain("average");
    }

    @Test
    void incompletePathsSaySo() throws Exception {
        plainTrace();
        span("limited", "root", "Limited.run", SpanKind.INTERNAL, 1, 5, null, Map.of("optic.components.dropped", "54"));

        for (String view : List.of("flow", "steps", "waterfall", "")) {
            assertThat(page("?view=" + view)).contains("54 more calls were not recorded");
        }
    }

    @Test
    void largeRequestsOfferEverything() throws Exception {
        plainTrace();
        for (int i = 0; i < 40; i++) {
            component("c" + i, "service", "C" + i + ".run", 1, 0, null);
        }

        String reduced = page("?view=flow");
        assertThat(reduced).contains("+40 more", "&amp;all=true", "and 35 more").doesNotContain("C39.run");
        assertThat(page("?view=flow&all=true")).contains("C39.run").doesNotContain("+40 more");
    }

    @Test
    void servicesOpenAndCloseWithPlainLinks() throws Exception {
        twoServices(null);

        String closed = page("?view=flow&open=none");
        assertThat(closed)
                .contains("aria-label=\"Expand payments\"", "aria-label=\"Expand shop\"", "Expand all", "1 class")
                .contains("open=remote", "open=all")
                .doesNotContain("class=\"node");
        String one = page("?view=flow&open=remote");
        assertThat(one).contains("aria-label=\"Collapse payments\"", "aria-label=\"Expand shop\"", "open=none");
        assertThat(page("?view=flow&open=all"))
                .contains("aria-label=\"Collapse payments\"", "aria-label=\"Collapse shop\"")
                .containsPattern("id=\"flow-expand\"[^>]*aria-disabled=\"true\"");
    }

    @Test
    void diagramIsDrawnForTheReportedWidth() throws Exception {
        twoServices(null);
        page("");

        String fragment = get("/optic/fragments/flow?traceId=" + traceId + "&width=500&open=all&spanId=remote");
        assertThat(fragment)
                .contains("id=\"flow-view\"", "data-room=\"500\"", "span=remote")
                .doesNotContain("<html", "id=\"span-panel\"");
        assertThat(get("/optic/fragments/flow?traceId=" + traceId + "&width=-5&open=unknown,%3Cb%3E"))
                .contains("data-room=\"280\"")
                .doesNotContain("<b>\"");
    }

    @Test
    void singleServiceHasNothingToCollapse() throws Exception {
        networkTrace();

        assertThat(page("?view=flow"))
                .contains("PaymentClient")
                .doesNotContain("Expand all", "Collapse all", "class=\"toggle\"");
    }

    @Test
    void servicesAndCallsHaveDetails() throws Exception {
        twoServices("CardException");
        // With several services the page starts with the one the headline is about.
        assertThat(page("?view=flow&open=none")).contains("Selected service", "Failed here");

        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=remote&view=flow"))
                .contains("Selected service", "called by", "PaymentClient.charge", "Status 502")
                .contains("payments@h:1", "time inside", "slowest classes", "Gateway.charge", "failed in")
                .contains("CardException", "Logs of payments in this trace", "Overview of payments");
        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=call&view=flow"))
                .contains("Selected network call", "shop → payments", "goes to", "in payments", "on the way", "20 ms");
        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=charge&view=flow"))
                .contains("Selected step", "runs in", "data-service=\"remote\"");
    }

    @Test
    void failedServiceNamesTheExceptionOfItsStep() throws Exception {
        newTrace("502", "BadGateway");
        var payments = new InstanceId("payments", "h", 1, start);
        span("call", "service", "http post", SpanKind.CLIENT, 50, 80, "BadGateway", target());
        // An exception handler answered, so the request itself carries no exception.
        spans.add(new SpanRecord(
                traceId,
                "remote",
                "call",
                "http post /pay",
                SpanKind.SERVER,
                payments,
                start.plusMillis(60),
                Duration.ofMillis(60),
                SpanStatus.ERROR,
                null,
                null,
                Map.of("status", "504")));
        remote(
                payments,
                "charge",
                "remote",
                "Gateway.charge",
                SpanKind.INTERNAL,
                61,
                55,
                "GatewayTimeout",
                Map.of(SpanRecord.COMPONENT_ATTRIBUTE, "service"));
        page("");

        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=remote&view=flow"))
                .contains("<strong>GatewayTimeout</strong>");
    }

    @Test
    void callToAServiceWithoutOpticSaysSo() throws Exception {
        networkTrace();
        page("");

        assertThat(get("/optic/fragments/span?traceId=" + traceId + "&spanId=call&view=flow"))
                .contains("shop → payments.example.com", "this service does not send its data here")
                .doesNotContain("on the way");
    }

    @Test
    void severalApplicationsAreNamedInSteps() throws Exception {
        networkTrace();
        spans.add(new SpanRecord(
                traceId,
                "remote",
                "call",
                "http post /pay",
                SpanKind.SERVER,
                new InstanceId("payments", "h", 1, start),
                start.plusMillis(60),
                Duration.ofMillis(10),
                SpanStatus.OK,
                null,
                null,
                Map.of()));

        assertThat(page("?view=steps")).contains("<span class=\"service\">payments</span>");
        assertThat(page("?view=flow")).doesNotContain("No details inside");
    }

    @Test
    void rendersTheDeepestPossibleTrace() throws Exception {
        plainTrace();
        String parent = "service";
        for (int i = 0; i < 190; i++) {
            component("d" + i, parent, "D" + i + ".run", 1, 5, null);
            parent = "d" + i;
        }

        String steps = page("?view=steps");
        assertThat(steps).contains("D189.run");
        for (String tag : List.of("li", "ol")) {
            assertThat(steps.split("<" + tag + "[ >]", -1)).hasSameSizeAs(steps.split("</" + tag + ">", -1));
        }
        assertThat(page("?view=flow&all=true")).contains("D189.run");
    }

    @Test
    void namesFromSpansAreEscaped() throws Exception {
        plainTrace();
        span("x", "service", "<img src=x>", SpanKind.CLIENT, 1, 5, "<b>", Map.of("client.name", "\"><script>"));

        for (String view : List.of("flow", "steps", "waterfall")) {
            assertThat(page("?view=" + view)).doesNotContain("<img", "\"><script>", "<b>:");
        }
    }

    private void plainTrace() {
        newTrace("200", null);
    }

    private void networkTrace() {
        newTrace("200", null);
        component("client", "service", "PaymentClient.charge", 40, 100, null);
        span("call", "client", "http post", SpanKind.CLIENT, 50, 80, null, target());
    }

    private void twoServices(@Nullable String error) {
        newTrace("200", error);
        component("client", "service", "PaymentClient.charge", 40, 100, error);
        span("call", "client", "http post", SpanKind.CLIENT, 50, 80, error, target());
        var payments = new InstanceId("payments", "h", 1, start);
        remote(payments, "remote", "call", "http post /pay", SpanKind.SERVER, 60, 60, error, Map.of("status", "502"));
        remote(
                payments,
                "charge",
                "remote",
                "Gateway.charge",
                SpanKind.INTERNAL,
                61,
                55,
                error,
                Map.of(SpanRecord.COMPONENT_ATTRIBUTE, "service"));
    }

    private void remote(
            InstanceId instance,
            String id,
            String parent,
            String name,
            SpanKind kind,
            long at,
            long millis,
            @Nullable String error,
            Map<String, String> attributes) {
        spans.add(new SpanRecord(
                traceId,
                id,
                parent,
                name,
                kind,
                instance,
                start.plusMillis(at),
                Duration.ofMillis(millis),
                error == null ? SpanStatus.OK : SpanStatus.ERROR,
                error,
                null,
                attributes));
    }

    private void failedTrace() {
        newTrace("504", "TimeoutException");
        component("client", "service", "PaymentClient.charge", 40, 100, "TimeoutException");
        span("call", "client", "http post", SpanKind.CLIENT, 50, 80, "TimeoutException", target());
    }

    private void handledTrace() {
        newTrace("200", null);
        component("client", "service", "PaymentClient.charge", 40, 100, "TimeoutException");
    }

    private void repeatedTrace() {
        newTrace("200", null);
        for (int i = 0; i < 5; i++) {
            component("find" + i, "service", "ItemRepository.findById", 10 + i * 35, 30, null);
        }
    }

    private void newTrace(String status, @Nullable String error) {
        traceId = UUID.randomUUID().toString().replace("-", "");
        span("root", null, "http get /cart", SpanKind.SERVER, 0, 200, error, Map.of("status", status));
        component("service", "root", "CartService.load", 5, 190, error);
    }

    private static Map<String, String> target() {
        return Map.of("client.name", "payments.example.com");
    }

    private void component(String id, String parent, String name, long at, long millis, @Nullable String error) {
        span(
                id,
                parent,
                name,
                SpanKind.INTERNAL,
                at,
                millis,
                error,
                Map.of(SpanRecord.COMPONENT_ATTRIBUTE, "service", "code.function.name", "com.shop." + name));
    }

    private void span(
            String id,
            @Nullable String parent,
            String name,
            SpanKind kind,
            long at,
            long millis,
            @Nullable String error,
            Map<String, String> attributes) {
        spans.add(new SpanRecord(
                traceId,
                id,
                parent,
                name,
                kind,
                identity.current(),
                start.plusMillis(at),
                Duration.ofMillis(millis),
                error == null ? SpanStatus.OK : SpanStatus.ERROR,
                error,
                error == null ? null : "it broke",
                attributes));
    }

    private String page(String query) throws Exception {
        store.write(List.copyOf(spans));
        spans.clear();
        return get("/optic/traces/" + traceId + query);
    }

    private String get(String url) throws Exception {
        var response = mvc.perform(MockMvcRequestBuilders.get(url)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        return response.getContentAsString(StandardCharsets.UTF_8);
    }
}

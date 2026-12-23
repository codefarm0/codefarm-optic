package in.codefarm.optic.query;

import static in.codefarm.optic.query.TracePaths.failedRequest;
import static in.codefarm.optic.query.TracePaths.request;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.query.FlowDiagram.Box;
import in.codefarm.optic.query.FlowDiagram.Hop;
import in.codefarm.optic.query.FlowDiagram.Node;
import in.codefarm.optic.query.FlowDiagram.Wire;
import in.codefarm.optic.testing.Fixtures;
import java.awt.Rectangle;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

class FlowDiagramTest {

    @Test
    void drawsOneBoxPerServiceWithTheStepsInside() {
        FlowDiagram flow = request(100, "200")
                .component("controller", "http", "OrderController.place", 0, 100)
                .component("find", "controller", "ProductCatalog.find", 1, 5)
                .component("client", "controller", "PaymentClient.charge", 10, 80)
                .call("call", "client", "payments.example.com", 11, 70, null)
                .path()
                .flow(false);

        assertThat(flow.boxes()).extracting(Box::name).containsExactly("shop", "payments.example.com");
        assertThat(flow.boxes()).extracting(Box::opaque).containsExactly(false, true);
        // The HTTP span is the box, not a step.
        assertThat(flow.nodes()).extracting(Node::id).containsExactly("n1", "n2", "n3", "n4");
        assertThat(flow.nodes()).extracting(Node::opaque).containsExactly(false, false, false, true);
        assertThat(flow.wires()).extracting(Wire::id).containsExactly("w-n1", "w-n2", "w-n4", "w-n3", "w-end");
        assertThat(flow.wires().get(2).call()).isNotNull();
        assertThat(flow.wires().get(2).label()).isNotNull();
        assertThat(flow.failed()).isFalse();
        assertCleanLayout(flow);
    }

    @Test
    void hopsFollowTheCallsAndCarryErrorsBackUntilHandled() {
        FlowDiagram flow = request(100, "200")
                .component("service", "http", "ProductService.details", 0, 100)
                .component("client", "service", "ReviewClient.fetch", 10, 50, "IOException")
                .call("call", "client", "reviews", 11, 40, "IOException")
                .path()
                .flow(false);

        assertThat(flow.hops()).extracting(Hop::wire).containsExactly("w-n1", "w-n2", "w-n3", "w-n3", "w-n2", "w-end");
        assertThat(flow.hops()).extracting(Hop::back).containsExactly(false, false, false, true, true, false);
        assertThat(flow.hops()).extracting(Hop::failed).containsExactly(false, false, false, true, true, false);
        assertThat(flow.hops())
                .extracting(Hop::caption)
                .containsExactly(
                        "The request arrives at ProductService.details",
                        "ProductService.details calls ReviewClient.fetch",
                        "ReviewClient.fetch calls reviews over the network",
                        "ReviewClient.fetch passes the error on",
                        "ProductService.details handles the error and carries on",
                        null);
    }

    @Test
    void failureReachesTheEnd() {
        FlowDiagram flow = failedRequest(100, "500")
                .component("service", "http", "S.run", 0, 100, "IllegalStateException")
                .path()
                .flow(false);

        assertThat(flow.failed()).isTrue();
        assertThat(flow.hops().getLast().failed()).isTrue();
        assertThat(flow.wires().getLast().failed()).isTrue();
    }

    @Test
    void showsStepsOfAnotherServiceWhenTheyAreKnown() {
        FlowDiagram flow = request(100, "200")
                .component("service", "http", "S.run", 0, 90)
                .call("call", "service", "stock", 10, 50, null)
                .from(new InstanceId("stock-service", "host-c", 8080, Fixtures.T0))
                .span("remote", "call", "http get /stock", SpanKind.SERVER, 15, 40, null, Map.of())
                .component("stock", "remote", "StockController.get", 16, 30)
                .path()
                .flow(false);

        assertThat(flow.boxes()).extracting(Box::name).containsExactly("shop", "stock-service");
        assertThat(flow.boxes().getLast().opaque()).isFalse();
        assertThat(flow.boxes().getLast().remote()).isTrue();
        assertThat(flow.nodes()).extracting(node -> node.step().name()).containsExactly("S.run", "StockController.get");
        assertCleanLayout(flow);
    }

    @Test
    void requestWithoutComponentsDrawsTheRequestItself() {
        assertThat(request(100, "200").path().flow(false).nodes())
                .singleElement()
                .matches(node -> node.step().type() == StepType.SERVER);

        FlowDiagram flow = request(100, "200")
                .call("call", "http", "stock", 10, 50, null)
                .path()
                .flow(false);
        assertThat(flow.nodes()).hasSize(2);
        assertCleanLayout(flow);
    }

    @Test
    void localStepsInsideANetworkCallAreKept() {
        FlowDiagram flow = request(100, "200")
                .component("service", "http", "S.run", 0, 90)
                .call("call", "service", "stock", 10, 50, null)
                .component("interceptor", "call", "TokenInterceptor.intercept", 11, 2)
                .path()
                .flow(false);

        assertThat(flow.nodes()).extracting(node -> node.step().name()).contains("TokenInterceptor.intercept");
        assertThat(flow.boxes()).hasSize(2);
        assertCleanLayout(flow);
    }

    @Test
    void severalRequestsWithOneTraceIdGetABoxEach() {
        FlowDiagram flow = request(100, "200")
                .component("a", "http", "A.run", 0, 90)
                .span("second", null, "http get /b", SpanKind.SERVER, 200, 50, null, Map.of())
                .component("b", "second", "B.run", 201, 40)
                .path()
                .flow(false);

        assertThat(flow.boxes()).hasSize(2);
        assertThat(flow.hops()).extracting(Hop::wire).containsExactly("w-n1", "w-n1", "w-n3", "w-end");
        assertCleanLayout(flow);
    }

    @Test
    void largeRequestsKeepOnlyTheSlowestAndFailedBranches() {
        var trace = request(1000, "200").component("service", "http", "S.run", 0, 1000);
        for (int i = 0; i < 40; i++) {
            trace.component("c" + i, "service", "C" + i + ".run", i * 20, i == 20 ? 19 : 1)
                    .component("d" + i, "c" + i, "D" + i + ".run", i * 20, 1);
        }
        trace.component("bad", "service", "Bad.run", 900, 1, "IOException");
        RequestPath path = trace.path();

        FlowDiagram reduced = path.flow(false);
        FlowDiagram full = path.flow(true);

        assertThat(full.hiddenSteps()).isZero();
        assertThat(full.nodes()).hasSize(82);
        // The service itself is slowest here, so only the failed branch is kept next to it.
        assertThat(reduced.nodes())
                .extracting(node -> node.step() == null
                        ? "+" + node.hiddenSteps()
                        : node.step().name())
                .containsExactly("S.run", "+80", "Bad.run");
        assertThat(reduced.hiddenSteps()).isEqualTo(80);
        assertCleanLayout(reduced);
        assertCleanLayout(full);
    }

    /** Seeded by the repetition, so a failure can be reproduced. */
    @RepeatedTest(50)
    void neverOverlapsWhateverTheShape(RepetitionInfo repetition) {
        var random = new Random(repetition.getCurrentRepetition());
        var trace = request(1000, "200");
        String[] parents = new String[40];
        for (int i = 0; i < parents.length; i++) {
            String parent = i == 0 ? "http" : parents[random.nextInt(i)];
            parents[i] = "s" + i;
            if (i > 0 && random.nextInt(3) == 0) {
                trace.call("s" + i, parent, "host" + i, i, 5, random.nextInt(4) == 0 ? "IOException" : null);
                if (random.nextBoolean()) {
                    trace.span("r" + i, "s" + i, "http get /" + i, SpanKind.SERVER, i, 4, null, Map.of());
                    parents[i] = "r" + i;
                }
            } else {
                trace.component("s" + i, parent, "C" + i + ".run", i, 5);
            }
        }

        assertCleanLayout(trace.path().flow(true));
        assertCleanLayout(trace.path().flow(false));
    }

    private static void assertCleanLayout(FlowDiagram flow) {
        List<Box> boxes = flow.boxes();
        List<Node> nodes = flow.nodes();
        for (Box box : boxes) {
            assertThat(box.x()).isNotNegative();
            assertThat(box.y()).isNotNegative();
            assertThat(box.x() + box.width()).isLessThanOrEqualTo(flow.width());
            assertThat(box.y() + box.height()).isLessThanOrEqualTo(flow.height());
        }
        forEachPair(
                boxes.size(),
                (a, b) -> assertThat(overlap(
                                area(
                                        boxes.get(a).x(),
                                        boxes.get(a).y(),
                                        boxes.get(a).width(),
                                        boxes.get(a).height()),
                                area(
                                        boxes.get(b).x(),
                                        boxes.get(b).y(),
                                        boxes.get(b).width(),
                                        boxes.get(b).height())))
                        .as("boxes %s and %s", boxes.get(a), boxes.get(b))
                        .isFalse());
        forEachPair(
                nodes.size(),
                (a, b) -> assertThat(overlap(area(nodes.get(a)), area(nodes.get(b))))
                        .as("steps %s and %s", nodes.get(a).id(), nodes.get(b).id())
                        .isFalse());
        assertThat(nodes)
                .allSatisfy(node -> assertThat(boxes)
                        .anyMatch(box -> node.x() >= box.x()
                                && node.y() >= box.y()
                                && node.x() + FlowDiagram.NODE_WIDTH <= box.x() + box.width()
                                && node.y() + FlowDiagram.NODE_HEIGHT <= box.y() + box.height()));
        assertThat(flow.start().y()).isNotNegative();
        assertThat(flow.end().y()).isLessThan(flow.height());
        assertThat(flow.wires()).extracting(Wire::id).doesNotHaveDuplicates();
        assertThat(flow.wires())
                .extracting(Wire::id)
                .containsAll(flow.hops().stream().map(Hop::wire).toList());
    }

    private static Rectangle area(Node node) {
        return area(node.x(), node.y(), FlowDiagram.NODE_WIDTH, FlowDiagram.NODE_HEIGHT);
    }

    private static Rectangle area(int x, int y, int width, int height) {
        return new Rectangle(x, y, width, height);
    }

    private static boolean overlap(Rectangle a, Rectangle b) {
        return a.intersects(b);
    }

    private static void forEachPair(int size, BiConsumer<Integer, Integer> check) {
        IntStream.range(0, size).forEach(a -> IntStream.range(a + 1, size).forEach(b -> check.accept(a, b)));
    }
}

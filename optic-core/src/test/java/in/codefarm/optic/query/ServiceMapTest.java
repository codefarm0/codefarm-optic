package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.INSTANCE_A;
import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.InstanceId;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.query.ServiceMapDiagram.Box;
import in.codefarm.optic.query.ServiceMapDiagram.Label;
import in.codefarm.optic.query.ServiceMapDiagram.Line;
import in.codefarm.optic.store.memory.InMemoryConnectionStore;
import in.codefarm.optic.store.memory.InMemoryInstanceRegistry;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.testing.MutableClock;
import java.awt.geom.CubicCurve2D;
import java.awt.geom.Rectangle2D;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;

class ServiceMapTest {

    private static final Pattern NUMBER = Pattern.compile("-?\\d+\\.\\d");

    @Test
    void showsOnlyConnectionsThatWereSeen() {
        var clock = new MutableClock(T0);
        var connections = new InMemoryConnectionStore(clock, Duration.ofSeconds(10), Duration.ofHours(1), 10);
        var traces = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
        var registry = new InMemoryInstanceRegistry(clock, Duration.ofHours(1));
        var idle = new InstanceId("reports", "host-r", 8083, T0);
        for (InstanceId instance : List.of(INSTANCE_A, PAYMENTS, idle)) {
            registry.heartbeat(new InstanceInfo(instance, null, T0));
        }
        List<SpanRecord> spans = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            boolean error = i == 3;
            spans.add(span("t" + i, "call", null, SpanKind.CLIENT, INSTANCE_A, 10 + i, error));
            spans.add(span("t" + i, "answer", "call", SpanKind.SERVER, PAYMENTS, 5, error));
        }
        connections.write(spans);
        traces.write(spans.subList(0, 8));
        var query = new ServiceMapQuery(connections, registry, traces);
        TimeRange range = TimeRange.ending(T0, RangePreset.M5);

        ServiceMap map = query.map(range);

        assertThat(map.services()).containsExactly("payments", "shop");
        assertThat(map.unconnected()).containsExactly("reports");
        ServiceConnection connection = map.between("shop", "payments").orElseThrow();
        assertThat(connection.calls()).isEqualTo(10);
        assertThat(connection.errorRate()).isEqualTo(0.1);
        assertThat(connection.perMinute()).isEqualTo(2);
        assertThat(connection.isFailing()).isTrue();
        assertThat(map.isFailing("payments")).isTrue();
        assertThat(map.isFailing("shop")).isFalse();
        // The latest and slowest calls have no stored trace any more, the failed one has.
        assertThat(query.traces(connection, range)).isEqualTo(new ConnectionTraces(null, "t3", null));
    }

    @Test
    void findsServicesByPartOfTheName() {
        assertThat(shop().find("Pay")).contains("payments");
        assertThat(shop().find("web")).contains("web");
        assertThat(shop().find("unknown")).isEmpty();
    }

    @Test
    void drawsCallersLeftOfWhatTheyCall() {
        ServiceMapDiagram diagram = shop().diagram(options(ServiceMapSelection.none(), null));

        assertThat(box(diagram, "web").x()).isLessThan(box(diagram, "orders").x());
        assertThat(box(diagram, "orders").x())
                .isLessThan(box(diagram, "payments").x());
        assertThat(diagram.lines()).hasSize(5).noneMatch(Line::faded);
        assertThat(diagram.labels()).isNotEmpty();
        assertThat(diagram.width()).isLessThanOrEqualTo(1080);
        assertClean(diagram);
    }

    @Test
    void selectingAServiceFadesEverythingItIsNotConnectedTo() {
        ServiceMapDiagram diagram = shop().diagram(options(new ServiceMapSelection.Service("payments"), null));

        assertThat(diagram.boxes()).filteredOn(Box::faded).extracting(Box::name).containsExactly("stock", "web");
        assertThat(diagram.lines())
                .filteredOn(line -> !line.faded())
                .extracting(line -> line.connection().caller())
                .containsExactlyInAnyOrder("orders", "payments");
        assertThat(diagram.labels())
                .extracting(Label::connection)
                .allMatch(connection -> connection.touches("payments"));
    }

    @Test
    void focusDrawsOnlyDirectConnections() {
        ServiceMapDiagram diagram = shop().diagram(options(ServiceMapSelection.none(), "payments"));

        assertThat(diagram.boxes()).extracting(Box::name).containsExactly("bank", "orders", "payments");
    }

    @Test
    void servicesThatCallEachOtherGetBothLines() {
        var map = new ServiceMap(List.of(call("a", "b", 1, 0), call("b", "a", 1, 0)), Set.of("a", "b"));

        ServiceMapDiagram diagram = map.diagram(options(ServiceMapSelection.none(), null));

        assertThat(diagram.lines()).hasSize(2);
        assertClean(diagram);
    }

    @Test
    void nothingToDrawIsNoError() {
        assertThat(new ServiceMap(List.of(), Set.of("a"))
                        .diagram(options(ServiceMapSelection.none(), null))
                        .boxes())
                .isEmpty();
    }

    @Test
    void numbersDoNotChangeThePicture() {
        List<Box> before =
                shop().diagram(options(ServiceMapSelection.none(), null)).boxes();
        var busier = new ServiceMap(
                shop().connections().stream()
                        .map(c -> call(c.caller(), c.called(), c.called().hashCode() & 0xfff, 0))
                        .toList(),
                shop().reporting());

        assertThat(busier.diagram(options(ServiceMapSelection.none(), null)).boxes())
                .isEqualTo(before);
    }

    /** Seeded by the repetition, so a failure can be reproduced. */
    @RepeatedTest(40)
    void neverOverlapsOrRunsThroughABox(RepetitionInfo repetition) {
        var random = new Random(repetition.getCurrentRepetition());
        int services = 3 + random.nextInt(60);
        Map<String, ServiceConnection> connections = new TreeMap<>();
        for (int i = 0; i < services * 1.3; i++) {
            int from = random.nextInt(services);
            int to = random.nextInt(services);
            if (from != to) {
                connections.put(from + ">" + to, call("s" + from, "s" + to, random.nextInt(5000), 0));
            }
        }
        var map = new ServiceMap(List.copyOf(connections.values()), Set.of());
        for (int width : new int[] {1600, 1080, 700}) {
            assertClean(map.diagram(new ServiceMapOptions(width, ServiceMapSelection.none(), null)));
            map.services().stream()
                    .limit(5)
                    .forEach(name ->
                            assertClean(map.diagram(new ServiceMapOptions(width, ServiceMapSelection.none(), name))));
        }
    }

    private static void assertClean(ServiceMapDiagram diagram) {
        List<Rectangle2D> boxes = diagram.boxes().stream()
                .map(box -> (Rectangle2D)
                        new Rectangle2D.Double(box.x() + 1, box.y() + 1, box.width() - 2, box.height() - 2))
                .toList();
        var page = new Rectangle2D.Double(0, 0, diagram.width() + 1, diagram.height());
        for (int i = 0; i < boxes.size(); i++) {
            assertThat(page.contains(boxes.get(i))).isTrue();
            for (int j = i + 1; j < boxes.size(); j++) {
                assertThat(boxes.get(i).intersects(boxes.get(j)))
                        .as("%s and %s", diagram.boxes().get(i), diagram.boxes().get(j))
                        .isFalse();
            }
        }
        for (Line line : diagram.lines()) {
            for (double[] point : pointsOf(line)) {
                assertThat(boxes)
                        .as("%s at %s", line.connection(), point)
                        .noneMatch(box -> box.contains(point[0], point[1]));
            }
        }
    }

    /** Points along a line, sampled from its curves and the straight parts between them. */
    private static List<double[]> pointsOf(Line line) {
        List<Double> numbers = new ArrayList<>();
        Matcher matcher = NUMBER.matcher(line.path());
        while (matcher.find()) {
            numbers.add(Double.parseDouble(matcher.group()));
        }
        List<double[]> points = new ArrayList<>();
        for (int i = 0; i < numbers.size(); i += 8) {
            var curve = new CubicCurve2D.Double(
                    numbers.get(i),
                    numbers.get(i + 1),
                    numbers.get(i + 2),
                    numbers.get(i + 3),
                    numbers.get(i + 4),
                    numbers.get(i + 5),
                    numbers.get(i + 6),
                    numbers.get(i + 7));
            if (i > 0) {
                points.add(new double[] {(numbers.get(i - 2) + curve.x1) / 2, curve.y1});
            }
            for (double t = 0; t <= 1; t += 0.05) {
                double u = 1 - t;
                points.add(new double[] {
                    u * u * u * curve.x1
                            + 3 * u * u * t * curve.ctrlx1
                            + 3 * u * t * t * curve.ctrlx2
                            + t * t * t * curve.x2,
                    u * u * u * curve.y1
                            + 3 * u * u * t * curve.ctrly1
                            + 3 * u * t * t * curve.ctrly2
                            + t * t * t * curve.y2
                });
            }
        }
        return points;
    }

    private static ServiceMap shop() {
        return new ServiceMap(
                List.of(
                        call("orders", "payments", 200, 20),
                        call("orders", "stock", 300, 0),
                        call("payments", "bank", 190, 0),
                        call("web", "orders", 320, 1),
                        call("web", "stock", 900, 0)),
                Set.of("orders", "payments", "stock", "web"));
    }

    private static ServiceMapOptions options(ServiceMapSelection selection, @Nullable String focus) {
        return new ServiceMapOptions(1080, selection, focus);
    }

    private static Box box(ServiceMapDiagram diagram, String name) {
        return diagram.boxes().stream()
                .filter(box -> box.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static ServiceConnection call(String from, String to, long calls, long errors) {
        return new ServiceConnection(
                from, to, calls, errors, calls / 15.0, Duration.ofMillis(10), Duration.ofMillis(50), Duration.ZERO);
    }

    private static SpanRecord span(
            String traceId,
            String id,
            @Nullable String parent,
            SpanKind kind,
            InstanceId instance,
            long millis,
            boolean error) {
        return new SpanRecord(
                traceId,
                id,
                parent,
                "http get",
                kind,
                instance,
                T0,
                Duration.ofMillis(millis),
                error ? SpanStatus.ERROR : SpanStatus.OK,
                null,
                null,
                Map.of());
    }
}

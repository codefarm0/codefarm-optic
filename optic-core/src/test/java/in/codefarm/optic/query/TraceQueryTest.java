package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.log;
import static in.codefarm.optic.testing.Fixtures.span;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.SpanStatus;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import in.codefarm.optic.store.memory.InMemoryTraceStore;
import in.codefarm.optic.testing.MutableClock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class TraceQueryTest {

    private final MutableClock clock = new MutableClock(T0.plusSeconds(60));
    private final InMemoryTraceStore traces = new InMemoryTraceStore(clock, InMemoryTraceStore.Limits.defaults());
    private final InMemoryLogStore logs = new InMemoryLogStore(100);
    private final TraceQuery query = new TraceQuery(traces, logs);

    @Test
    void computesWaterfallOffsetsWidthsAndDepthInTreeOrder() {
        traces.write(List.of(
                span("t1", "root", null, T0, 1000),
                span("t1", "late-child", "root", T0.plusMillis(600), 400, SpanStatus.ERROR),
                span("t1", "early-child", "root", T0.plusMillis(100), 200),
                span("t1", "grandchild", "early-child", T0.plusMillis(150), 50)));

        TraceView view = query.detail("t1").orElseThrow();

        assertThat(view.spans())
                .extracting(WaterfallSpan::spanId)
                .containsExactly("root", "early-child", "grandchild", "late-child");
        assertThat(view.spans()).extracting(WaterfallSpan::depth).containsExactly(0, 1, 2, 1);
        WaterfallSpan late = view.span("late-child").orElseThrow();
        assertThat(late.offsetPercent()).isCloseTo(60, within(1e-9));
        assertThat(late.widthPercent()).isCloseTo(40, within(1e-9));
        assertThat(view.span("root").orElseThrow().barStyle()).isEqualTo("left:0.00%;width:100.00%");
        assertThat(view.selected(null).spanId()).isEqualTo("late-child");
        assertThat(view.selected("early-child").spanId()).isEqualTo("early-child");
    }

    @Test
    void tinySpansStayVisible() {
        traces.write(List.of(span("t1", "root", null, T0, 10_000), span("t1", "tiny", "root", T0, 0)));

        assertThat(query.detail("t1").orElseThrow().span("tiny").orElseThrow().widthPercent())
                .isGreaterThanOrEqualTo(0.5);
    }

    @Test
    void attachesTraceLogsOldestFirst() {
        traces.write(List.of(span("t1", "root", null, T0, 100)));
        logs.write(List.of(
                log(T0, LogLevel.INFO, "first", "t1"),
                log(T0.plusMillis(5), LogLevel.INFO, "other trace", "t2"),
                log(T0.plusMillis(10), LogLevel.ERROR, "second", "t1")));

        assertThat(query.detail("t1").orElseThrow().logs())
                .extracting(LogLine::message)
                .containsExactly("first", "second");
    }

    @Test
    void searchesAndListsRoutes() {
        traces.write(List.of(
                span("t1", "root", null, T0, 900, SpanStatus.ERROR), span("t2", "root", null, T0.plusSeconds(1), 5)));
        TimeRange range = TimeRange.ending(clock.instant(), RangePreset.M15);

        var slow = query.search(new TraceCriteria(range, InstanceScope.all(), null, Duration.ofMillis(100), false, 10));

        assertThat(slow).extracting(TraceRow::traceId).containsExactly("t1");
        assertThat(slow.getFirst().error()).isTrue();
        assertThat(query.routes(range, InstanceScope.all())).containsExactly("/api/orders/{id}");
        assertThat(query.detail("unknown")).isEmpty();
    }
}

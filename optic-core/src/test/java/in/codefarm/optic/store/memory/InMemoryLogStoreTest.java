package in.codefarm.optic.store.memory;

import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.log;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.store.spi.InstanceFilter;
import in.codefarm.optic.store.spi.LogPage;
import in.codefarm.optic.store.spi.LogSearch;
import java.util.List;
import org.junit.jupiter.api.Test;

class InMemoryLogStoreTest {

    @Test
    void returnsNewestFirstAndKeepsOnlyCapacity() {
        var store = new InMemoryLogStore(3);
        store.write(List.of(
                log(T0, LogLevel.INFO, "one", null),
                log(T0.plusSeconds(1), LogLevel.INFO, "two", null),
                log(T0.plusSeconds(2), LogLevel.INFO, "three", null),
                log(T0.plusSeconds(3), LogLevel.INFO, "four", null)));

        assertThat(messages(store.find(search(null, null, null, 10)))).containsExactly("four", "three", "two");
    }

    @Test
    void traceIndexForgetsOverwrittenRecords() {
        var store = new InMemoryLogStore(2);
        store.write(List.of(
                log(T0, LogLevel.INFO, "t1-a", "t1"),
                log(T0.plusSeconds(1), LogLevel.INFO, "t1-b", "t1"),
                log(T0.plusSeconds(2), LogLevel.INFO, "t2-a", "t2")));

        assertThat(messages(store.find(search(null, null, "t1", 10)))).containsExactly("t1-b");
        assertThat(messages(store.find(search(null, null, "t2", 10)))).containsExactly("t2-a");
    }

    @Test
    void filtersByMinimumLevelAndCaseInsensitiveText() {
        var store = new InMemoryLogStore(10);
        store.write(List.of(
                log(T0, LogLevel.DEBUG, "Payment started", null),
                log(T0.plusSeconds(1), LogLevel.WARN, "Payment slow", null),
                log(T0.plusSeconds(2), LogLevel.ERROR, "Order failed", null)));

        assertThat(messages(store.find(search(LogLevel.WARN, "PAYMENT", null, 10))))
                .containsExactly("Payment slow");
        assertThat(messages(store.find(search(null, "orderservice", null, 10)))).hasSize(3);
    }

    @Test
    void pagesWithBeforeCursor() {
        var store = new InMemoryLogStore(10);
        store.write(List.of(
                log(T0, LogLevel.INFO, "a", null),
                log(T0.plusSeconds(1), LogLevel.INFO, "b", null),
                log(T0.plusSeconds(2), LogLevel.INFO, "c", null)));

        LogPage first = store.find(search(null, null, null, 2));
        LogPage second = store.find(new LogSearch(InstanceFilter.all(), null, null, null, first.nextBefore(), 2));

        assertThat(messages(first)).containsExactly("c", "b");
        assertThat(first.nextBefore()).isEqualTo(T0.plusSeconds(1));
        assertThat(messages(second)).containsExactly("a");
        assertThat(second.nextBefore()).isNull();
    }

    private static LogSearch search(LogLevel minLevel, String text, String traceId, int limit) {
        return new LogSearch(InstanceFilter.all(), minLevel, text, traceId, null, limit);
    }

    private static List<String> messages(LogPage page) {
        return page.records().stream().map(LogRecord::message).toList();
    }

    @Test
    void noisyServiceLosesItsOwnLinesFirst() {
        var store = new InMemoryLogStore(4);
        store.write(List.of(log(PAYMENTS, T0, LogLevel.INFO, "quiet", "t1")));
        for (int i = 1; i <= 10; i++) {
            store.write(List.of(log(T0.plusSeconds(i), LogLevel.INFO, "noisy-" + i, null)));
        }

        assertThat(messages(store.find(search(null, null, null, 10))))
                .containsExactly("noisy-10", "noisy-9", "noisy-8", "quiet");
        assertThat(messages(store.find(search(null, null, "t1", 10)))).containsExactly("quiet");
        assertThat(store.size()).isEqualTo(4);
    }

    @Test
    void pagesByTimeWhenServicesDeliverOutOfOrder() {
        var store = new InMemoryLogStore(10);
        store.write(List.of(
                log(T0.plusSeconds(1), LogLevel.INFO, "b", null), log(T0.plusSeconds(3), LogLevel.INFO, "d", null)));
        store.write(List.of(
                log(PAYMENTS, T0, LogLevel.INFO, "a", null),
                log(PAYMENTS, T0.plusSeconds(2), LogLevel.INFO, "c", null)));

        LogPage first = store.find(search(null, null, null, 2));
        LogPage second = store.find(new LogSearch(InstanceFilter.all(), null, null, null, first.nextBefore(), 2));

        assertThat(messages(first)).containsExactly("d", "c");
        assertThat(messages(second)).containsExactly("b", "a");
    }
}

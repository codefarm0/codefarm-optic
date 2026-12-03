package in.codefarm.optic.query;

import static in.codefarm.optic.testing.Fixtures.T0;
import static in.codefarm.optic.testing.Fixtures.log;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.model.LogLevel;
import in.codefarm.optic.store.memory.InMemoryLogStore;
import java.util.List;
import org.junit.jupiter.api.Test;

class LogQueryTest {

    @Test
    void searchesNewestFirstWithCursor() {
        var store = new InMemoryLogStore(10);
        store.write(List.of(
                log(T0, LogLevel.INFO, "a", "t1"),
                log(T0.plusSeconds(1), LogLevel.ERROR, "b", "t1"),
                log(T0.plusSeconds(2), LogLevel.INFO, "c", null)));
        var query = new LogQuery(store);

        LogLines first = query.search(new LogCriteria(InstanceScope.all(), null, null, null, null, 2));
        LogLines errors = query.search(new LogCriteria(InstanceScope.all(), LogLevel.ERROR, null, null, null, 10));

        assertThat(first.lines()).extracting(LogLine::message).containsExactly("c", "b");
        assertThat(first.nextBefore()).isEqualTo(T0.plusSeconds(1));
        assertThat(errors.lines()).extracting(LogLine::message).containsExactly("b");
        assertThat(errors.lines().getFirst().shortLogger()).isEqualTo("OrderService");
    }
}

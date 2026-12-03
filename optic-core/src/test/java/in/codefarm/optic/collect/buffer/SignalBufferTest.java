package in.codefarm.optic.collect.buffer;

import static in.codefarm.optic.testing.Fixtures.GET_ORDERS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SignalBufferTest {

    @Test
    void dropsSignalWhenBufferIsFullWithoutBlocking() {
        var buffer = new SignalBuffer(2, 1, 1);

        assertThat(buffer.offer(http())).isTrue();
        assertThat(buffer.offer(http())).isTrue();
        assertThat(buffer.offer(http())).isFalse();

        assertThat(buffer.dropped(SignalType.HTTP)).isEqualTo(1);
        assertThat(buffer.dropped(SignalType.SPAN)).isZero();
        assertThat(buffer.size(SignalType.HTTP)).isEqualTo(2);
    }

    @Test
    void drainEmptiesQueue() {
        var buffer = new SignalBuffer(10, 1, 1);
        buffer.offer(http());
        buffer.offer(http());

        List<HttpSignal> drained = new ArrayList<>();
        buffer.drainHttp(drained, 10);

        assertThat(drained).hasSize(2);
        assertThat(buffer.size(SignalType.HTTP)).isZero();
        assertThat(buffer.capacity(SignalType.HTTP)).isEqualTo(10);
    }

    private static HttpSignal http() {
        return new HttpSignal(GET_ORDERS, 1_000_000, 200, null, T0.toEpochMilli());
    }
}

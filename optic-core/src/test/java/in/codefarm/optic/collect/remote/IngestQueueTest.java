package in.codefarm.optic.collect.remote;

import static in.codefarm.optic.testing.Fixtures.PAYMENTS;
import static in.codefarm.optic.testing.Fixtures.T0;
import static org.assertj.core.api.Assertions.assertThat;

import in.codefarm.optic.collect.buffer.FlushBatch;
import in.codefarm.optic.collect.remote.IngestQueue.Result;
import in.codefarm.optic.model.InstanceInfo;
import java.util.List;
import org.junit.jupiter.api.Test;

class IngestQueueTest {

    private final IngestQueue queue = new IngestQueue();

    @Test
    void countsARepeatedBatchOnce() {
        assertThat(queue.offer(batch("a", 1, 10))).isEqualTo(Result.ACCEPTED);
        assertThat(queue.offer(batch("a", 1, 10))).isEqualTo(Result.DUPLICATE);
        assertThat(queue.offer(batch("b", 1, 10))).isEqualTo(Result.ACCEPTED);
        assertThat(queue.drain()).hasSize(2);
        assertThat(queue.offer(batch("a", 1, 10))).isEqualTo(Result.DUPLICATE);
        assertThat(queue.offer(batch("a", 2, 10))).isEqualTo(Result.ACCEPTED);
    }

    @Test
    void refusesMoreThanItCanHoldAndAcceptsTheSameBatchLater() {
        for (int i = 1; i <= IngestQueue.MAX_BATCHES; i++) {
            queue.offer(batch("a", i, 1));
        }
        ReceivedBatch next = batch("b", 1, 1);

        assertThat(queue.offer(next)).isEqualTo(Result.FULL);
        queue.drain();
        assertThat(queue.offer(next)).isEqualTo(Result.ACCEPTED);
    }

    @Test
    void limitsTheTotalSize() {
        assertThat(queue.offer(batch("a", 1, IngestQueue.MAX_BYTES))).isEqualTo(Result.ACCEPTED);
        assertThat(queue.offer(batch("a", 2, 1))).isEqualTo(Result.FULL);
    }

    private static ReceivedBatch batch(String sender, long sequence, long bytes) {
        var empty = new FlushBatch(new InstanceInfo(PAYMENTS, null, T0), List.of(), List.of(), List.of(), List.of());
        return new ReceivedBatch(sender, sequence, empty, 0, bytes);
    }
}

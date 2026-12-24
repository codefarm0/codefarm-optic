package in.codefarm.optic.collect.remote;

import in.codefarm.optic.collect.buffer.BatchSource;
import in.codefarm.optic.collect.buffer.FlushBatch;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Received batches waiting for the flusher, bounded in number and size (LLD §20.5). Remembers the last sequence number
 * of every sender, so a batch that is sent again because only the answer was lost counts once.
 */
public final class IngestQueue implements BatchSource {

    static final int MAX_BATCHES = 64;
    static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final int MAX_SENDERS = 1_000;

    private final List<FlushBatch> waiting = new ArrayList<>();
    private final Map<String, Long> lastSequences = new LinkedHashMap<>(16, 0.75f, true);
    private long waitingBytes;

    /** Adds a batch unless it was accepted before or there is no room for it. */
    public synchronized Result offer(ReceivedBatch received) {
        Long last = lastSequences.get(received.sender());
        if (last != null && received.sequence() <= last) {
            return Result.DUPLICATE;
        }
        if (waiting.size() >= MAX_BATCHES || waitingBytes + received.bytes() > MAX_BYTES) {
            return Result.FULL;
        }
        waiting.add(received.batch());
        waitingBytes += received.bytes();
        lastSequences.put(received.sender(), received.sequence());
        if (lastSequences.size() > MAX_SENDERS) {
            lastSequences.remove(lastSequences.keySet().iterator().next());
        }
        return Result.ACCEPTED;
    }

    @Override
    public synchronized List<FlushBatch> drain() {
        List<FlushBatch> drained = List.copyOf(waiting);
        waiting.clear();
        waitingBytes = 0;
        return drained;
    }

    /** What happened to an offered batch. */
    public enum Result {
        ACCEPTED,
        DUPLICATE,
        FULL
    }
}

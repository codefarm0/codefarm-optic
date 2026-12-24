package in.codefarm.optic.collect.buffer;

import java.util.List;

/** Batches received from other instances, waiting for the flusher thread to store them. */
@FunctionalInterface
public interface BatchSource {

    /** Removes and returns all waiting batches, oldest first. */
    List<FlushBatch> drain();
}

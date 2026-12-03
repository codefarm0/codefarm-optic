package in.codefarm.optic.autoconfigure;

import in.codefarm.optic.collect.buffer.SignalFlusher;
import org.springframework.context.SmartLifecycle;

/** Starts the flusher with the context and runs a final flush on shutdown (LLD §8.1, §13). */
final class OpticFlusherLifecycle implements SmartLifecycle {

    private final SignalFlusher flusher;

    OpticFlusherLifecycle(SignalFlusher flusher) {
        this.flusher = flusher;
    }

    @Override
    public void start() {
        flusher.start();
    }

    @Override
    public void stop() {
        flusher.stop();
    }

    @Override
    public boolean isRunning() {
        return flusher.isRunning();
    }

    /** Stop late (after the web server) so requests finishing during shutdown are still flushed. */
    @Override
    public int getPhase() {
        return SmartLifecycle.DEFAULT_PHASE - 1024;
    }
}

package in.codefarm.optic.collect.remote;

/** A received batch that sending again can't fix. */
public final class BatchRefusedException extends Exception {

    private static final long serialVersionUID = 1L;

    private final boolean tooLarge;

    private BatchRefusedException(String message, boolean tooLarge) {
        super(message);
        this.tooLarge = tooLarge;
    }

    static BatchRefusedException tooLarge(String message) {
        return new BatchRefusedException(message, true);
    }

    static BatchRefusedException malformed(String message) {
        return new BatchRefusedException(message, false);
    }

    public boolean isTooLarge() {
        return tooLarge;
    }
}

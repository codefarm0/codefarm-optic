package in.codefarm.optic.query;

/**
 * How to draw a {@link FlowDiagram}.
 *
 * @param width space available, in pixels
 * @param open services that show their steps
 * @param all whether to draw every step of a large service
 */
public record FlowOptions(int width, OpenServices open, boolean all) {

    /** Fits a laptop screen; used until the browser has told its width. */
    public static final int DEFAULT_WIDTH = 1080;

    private static final int MIN_WIDTH = 280;
    private static final int MAX_WIDTH = 10_000;

    /** Limits the width, which comes from the browser. */
    public FlowOptions {
        width = Math.clamp(width, MIN_WIDTH, MAX_WIDTH);
    }
}

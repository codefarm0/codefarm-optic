package in.codefarm.optic.query;

import org.jspecify.annotations.Nullable;

/**
 * How to draw a {@link ServiceMap}.
 *
 * @param width space available, in pixels
 * @param selection what to highlight
 * @param focus service to draw alone with its direct connections, or {@code null} for the whole map
 */
public record ServiceMapOptions(
        int width, ServiceMapSelection selection, @Nullable String focus) {

    /** Fits a laptop screen; used until the browser has told its width. */
    public static final int DEFAULT_WIDTH = 1080;

    private static final int MIN_WIDTH = 280;
    private static final int MAX_WIDTH = 10_000;

    /** Limits the width, which comes from the browser. */
    public ServiceMapOptions {
        width = Math.clamp(width, MIN_WIDTH, MAX_WIDTH);
    }
}

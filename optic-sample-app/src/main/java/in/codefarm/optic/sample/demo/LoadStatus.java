package in.codefarm.optic.sample.demo;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What the load generator is doing.
 *
 * @param running whether load is being generated
 * @param settings current settings, if running
 * @param stopsAt when it stops by itself, if running
 * @param sent requests sent since the last start
 */
public record LoadStatus(
        boolean running,
        @Nullable LoadSettings settings,
        @Nullable Instant stopsAt,
        long sent) {}

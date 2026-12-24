package in.codefarm.optic.query;

import org.jspecify.annotations.Nullable;

/**
 * Example traces of a connection that are still stored.
 *
 * @param latest trace with the latest call
 * @param failed trace with the latest failed call
 * @param slowest trace with the slowest call
 */
public record ConnectionTraces(
        @Nullable String latest,
        @Nullable String failed,
        @Nullable String slowest) {

    public boolean isEmpty() {
        return latest == null && failed == null && slowest == null;
    }
}

package in.codefarm.optic.query;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One page of log lines, newest first.
 *
 * @param lines log lines
 * @param nextBefore cursor for older lines, or {@code null} if there are none
 */
public record LogLines(List<LogLine> lines, @Nullable Instant nextBefore) {

    public LogLines {
        lines = List.copyOf(lines);
    }
}

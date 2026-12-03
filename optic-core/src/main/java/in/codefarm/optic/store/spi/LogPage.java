package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.LogRecord;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One page of log records.
 *
 * @param records records, newest first
 * @param nextBefore cursor for the next (older) page, or {@code null} if there is none
 */
public record LogPage(List<LogRecord> records, @Nullable Instant nextBefore) {

    /** Copies the record list. */
    public LogPage {
        records = List.copyOf(records);
    }
}

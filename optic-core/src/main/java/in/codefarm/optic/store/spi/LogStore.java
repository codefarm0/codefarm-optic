package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.LogRecord;
import java.util.List;

/**
 * Stores captured log records.
 *
 * <p>Writes are batched from a single flusher thread and must not throw for transient failures. The store owns
 * retention.
 */
public interface LogStore {

    /**
     * Writes log records.
     *
     * @param records records to write, oldest first
     */
    void write(List<LogRecord> records);

    /**
     * Searches log records, newest first.
     *
     * @param search filters, cursor and limit
     * @return one page of records and the cursor for the next page
     */
    LogPage find(LogSearch search);
}

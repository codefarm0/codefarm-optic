package in.codefarm.optic.query;

import in.codefarm.optic.store.spi.LogPage;
import in.codefarm.optic.store.spi.LogSearch;
import in.codefarm.optic.store.spi.LogStore;

/** Live tail and search over captured logs. */
public final class LogQuery {

    private final LogStore logs;

    public LogQuery(LogStore logs) {
        this.logs = logs;
    }

    public LogLines search(LogCriteria criteria) {
        LogPage page = logs.find(new LogSearch(
                criteria.scope().toFilter(),
                criteria.minLevel(),
                criteria.text(),
                criteria.traceId(),
                criteria.before(),
                criteria.limit()));
        return new LogLines(page.records().stream().map(LogLine::of).toList(), page.nextBefore());
    }
}

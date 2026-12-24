package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import in.codefarm.optic.model.InstanceInfo;
import in.codefarm.optic.model.LogRecord;
import in.codefarm.optic.model.SpanRecord;
import java.util.List;

/**
 * Everything one instance produced since its previous flush. An empty batch still tells that the instance is alive.
 *
 * @param instance the instance, with its last contact
 * @param http HTTP buckets
 * @param business business metric samples
 * @param spans finished spans
 * @param logs log records
 */
public record FlushBatch(
        InstanceInfo instance,
        List<HttpBucket> http,
        List<BusinessSample> business,
        List<SpanRecord> spans,
        List<LogRecord> logs) {

    public FlushBatch {
        http = List.copyOf(http);
        business = List.copyOf(business);
        spans = List.copyOf(spans);
        logs = List.copyOf(logs);
    }

    /** Number of records of all kinds. */
    public int size() {
        return http.size() + business.size() + spans.size() + logs.size();
    }

    /** The records from {@code from} (inclusive) to {@code to} (exclusive), counted across all kinds in order. */
    public FlushBatch slice(int from, int to) {
        int businessStart = http.size();
        int spanStart = businessStart + business.size();
        int logStart = spanStart + spans.size();
        return new FlushBatch(
                instance,
                part(http, from, to),
                part(business, from - businessStart, to - businessStart),
                part(spans, from - spanStart, to - spanStart),
                part(logs, from - logStart, to - logStart));
    }

    private static <T> List<T> part(List<T> records, int from, int to) {
        int start = Math.clamp(from, 0, records.size());
        return records.subList(start, Math.clamp(to, start, records.size()));
    }
}

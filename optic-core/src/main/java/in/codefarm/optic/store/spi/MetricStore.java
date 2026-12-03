package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.BusinessSample;
import in.codefarm.optic.model.HttpBucket;
import java.util.List;

/**
 * Stores aggregated HTTP buckets and business metric samples.
 *
 * <p>Contract for implementations:
 *
 * <ul>
 *   <li>Writes are batched and called from a single flusher thread. They must not throw for transient failures:
 *       log, drop and count instead.
 *   <li>A write may contain a bucket whose series and start already exist (partial flush). The store must merge it
 *       with {@link HttpBucket#merge(HttpBucket)} / {@link BusinessSample#merge(BusinessSample)}.
 *   <li>Queries return raw buckets. Aggregation and percentiles are computed by the query layer, so every store gets
 *       correct cross-instance percentiles for free.
 *   <li>The store owns retention.
 * </ul>
 */
public interface MetricStore {

    /**
     * Writes HTTP buckets, merging those whose series and start already exist.
     *
     * @param buckets buckets to write
     */
    void writeHttp(List<HttpBucket> buckets);

    /**
     * Writes business samples, merging those whose series and start already exist.
     *
     * @param samples samples to write
     */
    void writeBusiness(List<BusinessSample> samples);

    /**
     * Finds HTTP buckets whose start lies within {@code [from, to)}.
     *
     * @param query filters
     * @return matching buckets in no particular order
     */
    List<HttpBucket> queryHttp(HttpQuery query);

    /**
     * Finds business samples whose bucket start lies within {@code [from, to)}.
     *
     * @param query filters
     * @return matching samples in no particular order
     */
    List<BusinessSample> queryBusiness(BusinessQuery query);
}

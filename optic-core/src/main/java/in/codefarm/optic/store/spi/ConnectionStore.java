package in.codefarm.optic.store.spi;

import in.codefarm.optic.model.ConnectionBucket;
import in.codefarm.optic.model.SpanRecord;
import java.time.Instant;
import java.util.List;

/**
 * Counts calls between services (LLD §20.8a). It gets the same spans as the {@link TraceStore} but outlives the traces,
 * so rarely used connections stay visible and error rates are not distorted by traces that are kept longer.
 *
 * <p>Contract for implementations:
 *
 * <ul>
 *   <li>Writes are batched and called from a single flusher thread. They must not throw for transient failures.
 *   <li>A call is a {@code CLIENT} span together with the {@code SERVER} span it caused in another application. The two
 *       may arrive in either order and in different writes. A call that nobody answered counts for the called host.
 *   <li>Calls of an application to itself are left out.
 *   <li>The store owns retention.
 * </ul>
 */
public interface ConnectionStore {

    /**
     * Counts the calls these spans complete.
     *
     * @param spans finished spans of any kind
     */
    void write(List<SpanRecord> spans);

    /**
     * Finds buckets whose start lies within {@code [from, to)}.
     *
     * @param from inclusive start
     * @param to exclusive end
     * @return matching buckets in no particular order
     */
    List<ConnectionBucket> find(Instant from, Instant to);
}

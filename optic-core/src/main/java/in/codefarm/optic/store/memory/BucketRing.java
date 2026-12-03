package in.codefarm.optic.store.memory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Fixed-size ring of time buckets for one series (LLD §7.1). Slot index is {@code (epochSecond / resolution) % size}.
 * A write into a slot holding an older bucket overwrites it; the same start merges; a newer start wins over a late
 * write of an older bucket.
 */
final class BucketRing<T> {

    private final @Nullable Object[] slots;
    private final long resolutionSeconds;
    private final Function<T, Instant> startOf;
    private final BinaryOperator<T> merge;

    BucketRing(int size, Duration resolution, Function<T, Instant> startOf, BinaryOperator<T> merge) {
        this.slots = new Object[size];
        this.resolutionSeconds = resolution.toSeconds();
        this.startOf = startOf;
        this.merge = merge;
    }

    synchronized void write(T bucket) {
        int index = indexOf(startOf.apply(bucket));
        T current = slotAt(index);
        if (current == null) {
            slots[index] = bucket;
            return;
        }
        int comparison = startOf.apply(current).compareTo(startOf.apply(bucket));
        if (comparison < 0) {
            slots[index] = bucket;
        } else if (comparison == 0) {
            slots[index] = merge.apply(current, bucket);
        }
    }

    /** Buckets whose start lies in {@code [from, to)}. */
    synchronized List<T> read(Instant from, Instant to) {
        List<T> result = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            T bucket = slotAt(i);
            if (bucket != null) {
                Instant start = startOf.apply(bucket);
                if (!start.isBefore(from) && start.isBefore(to)) {
                    result.add(bucket);
                }
            }
        }
        return result;
    }

    private int indexOf(Instant start) {
        return (int) Math.floorMod(Math.floorDiv(start.getEpochSecond(), resolutionSeconds), (long) slots.length);
    }

    @SuppressWarnings("unchecked")
    private @Nullable T slotAt(int index) {
        return (T) slots[index];
    }
}

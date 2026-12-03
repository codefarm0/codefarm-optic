package in.codefarm.optic.histogram;

import java.util.Arrays;

/** Fixed, upper-inclusive latency bucket boundaries shared by every Optic histogram (LLD §5.1). */
public final class HistogramBuckets {

    private static final long[] UPPER_BOUNDS_MILLIS = {
        1, 2, 5, 10, 20, 50, 75, 100, 150, 200, 300, 500, 750, 1000, 1500, 2000, 3000, 5000, 10000
    };

    /** Number of buckets including the final {@code +Inf} bucket. */
    public static final int COUNT = UPPER_BOUNDS_MILLIS.length + 1;

    private static final long[] UPPER_BOUNDS_MICROS =
            Arrays.stream(UPPER_BOUNDS_MILLIS).map(millis -> millis * 1000).toArray();

    private HistogramBuckets() {}

    public static int indexOfMicros(long micros) {
        for (int i = 0; i < UPPER_BOUNDS_MICROS.length; i++) {
            if (micros <= UPPER_BOUNDS_MICROS[i]) {
                return i;
            }
        }
        return COUNT - 1;
    }

    public static boolean isInfinite(int index) {
        return index == COUNT - 1;
    }

    /** Lower bound of the bucket in microseconds (exclusive, except 0 for the first bucket). */
    public static long lowerBoundMicros(int index) {
        return index == 0 ? 0 : UPPER_BOUNDS_MICROS[index - 1];
    }

    /** Upper bound in microseconds; {@link Long#MAX_VALUE} for the {@code +Inf} bucket. */
    public static long upperBoundMicros(int index) {
        return isInfinite(index) ? Long.MAX_VALUE : UPPER_BOUNDS_MICROS[index];
    }

    public static String label(int index) {
        return isInfinite(index) ? "+Inf" : UPPER_BOUNDS_MILLIS[index] + "ms";
    }
}

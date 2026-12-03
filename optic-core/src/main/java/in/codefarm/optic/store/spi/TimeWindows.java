package in.codefarm.optic.store.spi;

import java.time.Instant;
import java.util.Objects;

final class TimeWindows {

    private TimeWindows() {}

    static void requireOrdered(Instant from, Instant to) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("'to' must not be before 'from'");
        }
    }
}

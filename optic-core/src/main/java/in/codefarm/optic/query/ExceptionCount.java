package in.codefarm.optic.query;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * How often one exception type escaped an endpoint.
 *
 * @param type exception simple class name
 * @param count occurrences
 */
public record ExceptionCount(String type, long count) {

    static List<ExceptionCount> top(Map<String, Long> exceptions, int limit) {
        return exceptions.entrySet().stream()
                .map(entry -> new ExceptionCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(ExceptionCount::count)
                        .reversed()
                        .thenComparing(ExceptionCount::type))
                .limit(limit)
                .toList();
    }
}

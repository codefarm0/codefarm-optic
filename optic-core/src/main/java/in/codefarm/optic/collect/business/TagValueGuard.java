package in.codefarm.optic.collect.business;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Caps distinct values per tag per metric; further values collapse to {@value #OTHER} (LLD §8.5). */
public final class TagValueGuard {

    public static final String OTHER = "other";

    private final int maxValues;
    private final Map<String, Set<String>> seen = new ConcurrentHashMap<>();

    public TagValueGuard(int maxValues) {
        this.maxValues = maxValues;
    }

    public String guard(String metric, String tag, String value) {
        Set<String> values = seen.computeIfAbsent(metric + '\u0000' + tag, key -> ConcurrentHashMap.newKeySet());
        if (values.contains(value)) {
            return value;
        }
        if (values.size() >= maxValues) {
            return OTHER;
        }
        values.add(value);
        return value;
    }
}

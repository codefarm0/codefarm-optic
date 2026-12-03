package in.codefarm.optic.query;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Aligned time series sharing one x axis, shaped for uPlot: {@code [timestamps, series1, series2, ...]}.
 *
 * @param timestamps step starts in epoch seconds
 * @param series series name to values; {@code null} marks a step without data
 */
public record SeriesSet(List<Long> timestamps, Map<String, List<@Nullable Double>> series) {

    public SeriesSet {
        List<Long> axis = List.copyOf(timestamps);
        Map<String, List<@Nullable Double>> copy = new LinkedHashMap<>();
        series.forEach((name, values) -> {
            if (values.size() != axis.size()) {
                throw new IllegalArgumentException("Series '" + name + "' does not match the timestamp count");
            }
            copy.put(name, Collections.unmodifiableList(new ArrayList<>(values)));
        });
        timestamps = axis;
        series = Collections.unmodifiableMap(copy);
    }

    public List<@Nullable Double> values(String name) {
        List<@Nullable Double> values = series.get(name);
        if (values == null) {
            throw new IllegalArgumentException("Unknown series " + name);
        }
        return values;
    }
}

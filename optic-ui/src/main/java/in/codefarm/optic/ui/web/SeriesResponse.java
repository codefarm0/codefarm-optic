package in.codefarm.optic.ui.web;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Chart data for uPlot.
 *
 * @param timestamps x axis in epoch seconds
 * @param unit unit of the y axis
 * @param series lines sharing the x axis
 */
public record SeriesResponse(List<Long> timestamps, String unit, List<Line> series) {

    /**
     * One line.
     *
     * @param label legend label
     * @param color stroke colour
     * @param values y values; {@code null} for gaps
     */
    public record Line(String label, String color, List<@Nullable Double> values) {}
}

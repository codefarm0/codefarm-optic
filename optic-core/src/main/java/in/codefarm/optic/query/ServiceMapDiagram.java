package in.codefarm.optic.query;

import java.util.List;

/**
 * A drawn {@link ServiceMap}; positions are pixels.
 *
 * @param width total width
 * @param height total height
 * @param boxes one box per service
 * @param lines one line per connection; highlighted and failing ones last, so they are drawn on top
 * @param labels numbers next to lines, where there is room for them
 */
public record ServiceMapDiagram(int width, int height, List<Box> boxes, List<Line> lines, List<Label> labels) {

    public ServiceMapDiagram {
        boxes = List.copyOf(boxes);
        lines = List.copyOf(lines);
        labels = List.copyOf(labels);
    }

    public String style() {
        return "width:" + width + "px;height:" + height + "px";
    }

    /**
     * A service.
     *
     * @param faded whether something else is selected
     */
    public record Box(String name, int x, int y, int width, int height, boolean faded) {

        public String style() {
            return "left:" + x + "px;top:" + y + "px;width:" + width + "px;height:" + height + "px";
        }
    }

    /**
     * Calls from one service to another.
     *
     * @param path SVG path of the line
     * @param arrow SVG path of the arrow head at the called service
     * @param thickness more for more calls
     * @param faded whether something else is selected
     */
    public record Line(ServiceConnection connection, String path, String arrow, String thickness, boolean faded) {}

    /** The numbers of a connection, centred on a point of its line. */
    public record Label(ServiceConnection connection, int x, int y) {

        public String style() {
            return "left:" + x + "px;top:" + y + "px";
        }
    }
}

package in.codefarm.optic.query;

import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * A {@link RequestPath} as positioned boxes, steps and lines, in pixels. The UI draws it as it is (LLD §19.7).
 *
 * @param width total width
 * @param height total height
 * @param boxes one box per service
 * @param nodes steps inside the boxes
 * @param wires lines between them
 * @param start where the request enters
 * @param end where the response leaves
 * @param failed whether the response reports a failure
 * @param hops the way of a request through the diagram, for the animation
 * @param hiddenSteps steps left out of a large request
 */
public record FlowDiagram(
        int width,
        int height,
        List<Box> boxes,
        List<Node> nodes,
        List<Wire> wires,
        Point start,
        Point end,
        boolean failed,
        List<Hop> hops,
        int hiddenSteps) {

    static final int NODE_WIDTH = 148;
    static final int NODE_HEIGHT = 54;

    public FlowDiagram {
        boxes = List.copyOf(boxes);
        nodes = List.copyOf(nodes);
        wires = List.copyOf(wires);
        hops = List.copyOf(hops);
    }

    public String style() {
        return "width:" + width + "px;height:" + height + "px";
    }

    /** A position. */
    public record Point(int x, int y) {

        public String style() {
            return position(x, y);
        }
    }

    /**
     * A service.
     *
     * @param remote whether it is another service than the one that received the request
     * @param opaque whether nothing is known about its inside
     */
    public record Box(String name, int x, int y, int width, int height, boolean remote, boolean opaque) {

        public String style() {
            return position(x, y) + ";width:" + width + "px;height:" + height + "px";
        }
    }

    /**
     * A step, or a placeholder for steps left out.
     *
     * @param id unique within the diagram
     * @param step the step; {@code null} for a placeholder
     * @param hiddenSteps number of steps a placeholder stands for
     * @param opaque whether this stands for another service that reported no spans
     */
    public record Node(String id, @Nullable PathStep step, int hiddenSteps, int x, int y, boolean opaque) {

        public String style() {
            return position(x, y) + ";width:" + NODE_WIDTH + "px;height:" + NODE_HEIGHT + "px";
        }
    }

    /**
     * A line.
     *
     * @param id unique within the diagram
     * @param path SVG path from caller to callee; for the last line, from the first step back to the end
     * @param call the network call the line stands for, if any
     * @param label where to write the name of that call; {@code null} if it is not written here
     * @param failed whether an error came back this way
     */
    public record Wire(
            String id,
            String path,
            @Nullable PathStep call,
            @Nullable Point label,
            boolean failed) {}

    /**
     * One move of the animation.
     *
     * @param wire id of the line to follow
     * @param node id of the node reached; {@code null} at the end
     * @param back whether the line is followed from callee to caller
     * @param network whether it is a network call
     * @param failed whether an error travels along
     * @param caption what happens; {@code null} to keep the previous caption
     */
    public record Hop(
            String wire,
            @Nullable String node,
            boolean back,
            boolean network,
            boolean failed,
            @Nullable String caption) {}

    private static String position(int x, int y) {
        return String.format(Locale.ROOT, "left:%dpx;top:%dpx", x, y);
    }
}

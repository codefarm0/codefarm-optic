package in.codefarm.optic.query;

import in.codefarm.optic.query.FlowDiagram.Hop;
import in.codefarm.optic.query.FlowDiagram.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Places a {@link RequestPath} from left to right: callees to the right of their caller, calls of one component from
 * top to bottom in call order, other services in boxes of their own. Every step without callees gets its own row, so
 * neither boxes nor steps can overlap. Not reusable.
 */
final class FlowLayout {

    static final int MAX_STEPS = 30;

    private static final int COLUMN_GAP = 32;
    private static final int BOX_PADDING = 14;
    private static final int BOX_HEADER = 34;
    private static final int NETWORK_GAP = 108;
    private static final int LEFT = 104;
    private static final int MARGIN = 8;
    // Room for a step with the header and padding of its own box, plus a gap to the next one.
    private static final int ROW = FlowDiagram.NODE_HEIGHT + BOX_HEADER + BOX_PADDING + 6;
    private static final int MARK_X = 43;
    private static final int MARK_EDGE = 60;
    private static final int MARK_OFFSET = 40;
    private static final int MARK_SPACE = 90;
    private static final String END_WIRE = "w-end";

    private final RequestPath path;
    private final @Nullable Set<Integer> kept;
    private final List<Box> boxes = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final List<Wire> wires = new ArrayList<>();
    private final List<Node> entries = new ArrayList<>();
    private final List<Hop> hops = new ArrayList<>();
    private int rows;
    private int hiddenSteps;

    FlowLayout(RequestPath path, boolean all) {
        this.path = path;
        this.kept = all || path.steps().size() <= MAX_STEPS ? null : importantSteps(path.steps());
    }

    FlowDiagram diagram() {
        for (PathStep root : path.roots()) {
            entries.addAll(placeService(root, new Box(root.application(), null, false)));
        }
        position();
        addHops();
        Point start = new Point(MARK_X, entries.getFirst().centerY - MARK_OFFSET);
        Point end = new Point(MARK_X, entries.getLast().centerY + MARK_OFFSET);
        List<FlowDiagram.Wire> lines = new ArrayList<>();
        entries.forEach(entry -> lines.add(entryWire(entry, start)));
        wires.forEach(wire -> lines.add(wire.toLine()));
        lines.add(endWire(end));
        return new FlowDiagram(
                boxes.stream().mapToInt(box -> box.x + box.width()).max().orElse(0) + MARGIN,
                Math.max(
                                boxes.stream()
                                        .mapToInt(box -> box.y + box.height())
                                        .max()
                                        .orElse(0),
                                end.y() + MARK_SPACE - MARK_OFFSET)
                        + MARGIN,
                boxes.stream().map(Box::toBox).toList(),
                nodes.stream().map(Node::toNode).toList(),
                lines,
                start,
                end,
                path.roots().getFirst().isFailed(),
                hops,
                hiddenSteps);
    }

    /** The branches that hold the slowest step or a failed step. */
    private static Set<Integer> importantSteps(List<PathStep> steps) {
        PathStep slowest =
                steps.stream().max(Comparator.comparing(PathStep::ownTime)).orElseThrow();
        Set<Integer> important = new HashSet<>();
        // Callees have higher indexes than their callers, so going backwards sees them first.
        for (PathStep step : steps.reversed()) {
            if (step.equals(slowest)
                    || step.isFailed()
                    || step.children().stream().anyMatch(child -> important.contains(child.index()))) {
                important.add(step.index());
            }
        }
        return important;
    }

    /** The HTTP server span is the box itself; its callees are the first steps inside. */
    private List<Node> placeService(PathStep service, Box box) {
        boxes.add(box);
        // DECISION: a server span that makes network calls itself, or has no steps, is drawn as a step. Otherwise its
        // calls would have no caller in the diagram, for example with component spans switched off.
        boolean isBox = service.type() == StepType.SERVER
                && !service.children().isEmpty()
                && service.children().stream().noneMatch(PathStep::isNetworkCall);
        if (!isBox) {
            return List.of(place(service, box, 0));
        }
        return items(service.children()).stream()
                .map(item -> item.step() == null ? placeholder(item, box, 0) : place(item.step(), box, 0))
                .toList();
    }

    private Node place(PathStep step, Box box, int column) {
        Node node = add(new Node("n" + step.index(), step, 0, box, column, false));
        List<Node> callees = new ArrayList<>();
        for (Item item : items(step.children())) {
            PathStep callee = item.step();
            if (callee != null && callee.isNetworkCall()) {
                callees.addAll(placeCall(node, callee, box));
                continue;
            }
            Node target = callee == null ? placeholder(item, box, column + 1) : place(callee, box, column + 1);
            wires.add(new Wire(node, target, null, false));
            callees.add(target);
        }
        node.setCenter(callees.isEmpty() ? nextRow() : (callees.getFirst().centerY + callees.getLast().centerY) / 2);
        return node;
    }

    /** A box to the right: with the other service's own steps when a shared store has them, else a closed one. */
    private List<Node> placeCall(Node caller, PathStep call, Box from) {
        List<Node> reached = new ArrayList<>();
        call.children().stream()
                .filter(child -> child.type() == StepType.SERVER)
                .forEach(service -> reached.addAll(placeService(service, new Box(service.application(), from, false))));
        if (reached.isEmpty()) {
            var box = new Box(call.target() == null ? call.name() : call.target(), from, true);
            boxes.add(box);
            Node node = add(new Node("n" + call.index(), call, 0, box, 0, true));
            node.setCenter(nextRow());
            reached.add(node);
        }
        for (Node node : reached) {
            wires.add(new Wire(caller, node, call, node == reached.getFirst()));
        }
        return reached;
    }

    private Node placeholder(Item item, Box box, int column) {
        Node node = add(new Node("m" + nodes.size(), null, item.hiddenSteps(), box, column, false));
        node.setCenter(nextRow());
        hiddenSteps += item.hiddenSteps();
        return node;
    }

    /** Steps to draw below one caller; neighbours that are left out share a placeholder. */
    private List<Item> items(List<PathStep> callees) {
        List<Item> items = new ArrayList<>();
        int hidden = 0;
        for (PathStep callee : besidesNetworkCalls(callees)) {
            if (kept != null && !kept.contains(callee.index())) {
                hidden += size(callee);
                continue;
            }
            if (hidden > 0) {
                items.add(new Item(null, hidden));
                hidden = 0;
            }
            items.add(new Item(callee, 0));
        }
        if (hidden > 0) {
            items.add(new Item(null, hidden));
        }
        return items;
    }

    /** Local steps inside a network call, such as a request interceptor, are drawn next to it. */
    private static List<PathStep> besidesNetworkCalls(List<PathStep> callees) {
        List<PathStep> result = new ArrayList<>();
        for (PathStep callee : callees) {
            result.add(callee);
            if (callee.isNetworkCall()) {
                result.addAll(besidesNetworkCalls(callee.children().stream()
                        .filter(child -> child.type() != StepType.SERVER)
                        .toList()));
            }
        }
        return result;
    }

    private static int size(PathStep step) {
        return 1 + step.children().stream().mapToInt(FlowLayout::size).sum();
    }

    private Node add(Node node) {
        nodes.add(node);
        node.box.columns = Math.max(node.box.columns, node.column + 1);
        return node;
    }

    private int nextRow() {
        return rows++ * ROW;
    }

    private void position() {
        for (Box box : boxes) {
            // Callers come first in the list, so their position is known.
            box.x = box.caller == null ? LEFT : box.caller.x + box.caller.width() + NETWORK_GAP;
            box.y = box.top - FlowDiagram.NODE_HEIGHT / 2 - BOX_HEADER;
        }
        int top = Math.min(
                boxes.stream().mapToInt(box -> box.y).min().orElse(0),
                entries.getFirst().centerY - MARK_SPACE + BOX_PADDING);
        boxes.forEach(box -> box.y -= top - 2);
        nodes.forEach(node -> node.centerY -= top - 2);
    }

    private FlowDiagram.Wire entryWire(Node entry, Point start) {
        int y = entry.centerY - 9;
        String line = line("M%d %dC80 %d 80 %d %d %d", MARK_EDGE, start.y(), start.y(), y, entry.x(), y);
        return new FlowDiagram.Wire(entry.wireId(), line, null, null, false);
    }

    private FlowDiagram.Wire endWire(Point end) {
        Node last = entries.getLast();
        int y = last.centerY + 9;
        String line = line("M%d %dC80 %d 80 %d %d %d", last.x(), y, y, end.y(), MARK_EDGE, end.y());
        return new FlowDiagram.Wire(
                END_WIRE,
                line,
                null,
                null,
                last.isFailed() || path.roots().getFirst().isFailed());
    }

    private void addHops() {
        for (Node entry : entries) {
            boolean first = entry == entries.getFirst();
            boolean last = entry == entries.getLast();
            hops.add(new Hop(
                    entry.wireId(),
                    entry.id,
                    false,
                    false,
                    false,
                    (first ? "The request arrives at " : "Next comes ") + entry.label()));
            follow(entry);
            hops.add(
                    last
                            ? new Hop(
                                    END_WIRE,
                                    null,
                                    false,
                                    false,
                                    entry.isFailed() || path.roots().getFirst().isFailed(),
                                    null)
                            : new Hop(entry.wireId(), null, true, false, entry.isFailed(), null));
        }
    }

    private void follow(Node caller) {
        for (Wire wire : wires) {
            if (wire.from != caller) {
                continue;
            }
            Node callee = wire.to;
            boolean network = wire.call != null;
            hops.add(new Hop(callee.wireId(), callee.id, false, network, false, caption(caller, wire)));
            follow(callee);
            boolean failed = wire.isFailed();
            hops.add(new Hop(callee.wireId(), caller.id, true, network, failed, failed ? errorCaption(caller) : null));
        }
    }

    private static String caption(Node caller, Wire wire) {
        PathStep call = wire.call;
        if (call != null) {
            return caller.label() + " calls " + call.target() + " over the network" + times(call);
        }
        PathStep callee = wire.to.step;
        return callee == null
                ? caller.label() + " runs " + wire.to.hiddenSteps + " more steps, not shown here"
                : caller.label() + " calls " + callee.name() + times(callee);
    }

    private static String times(PathStep step) {
        return step.isRepeated() ? ", " + step.calls() + " times" : "";
    }

    private static String errorCaption(Node caller) {
        return caller.label() + (caller.isFailed() ? " passes the error on" : " handles the error and carries on");
    }

    private static String line(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }

    /** A step to draw, or a number of steps left out. */
    private record Item(@Nullable PathStep step, int hiddenSteps) {}

    private static final class Box {
        private final String name;
        private final @Nullable Box caller;
        private final boolean opaque;
        private int columns = 1;
        private int top = Integer.MAX_VALUE;
        private int bottom = Integer.MIN_VALUE;
        private int x;
        private int y;

        private Box(String name, @Nullable Box caller, boolean opaque) {
            this.name = name;
            this.caller = caller;
            this.opaque = opaque;
        }

        private int width() {
            return columns * FlowDiagram.NODE_WIDTH + (columns - 1) * COLUMN_GAP + 2 * BOX_PADDING;
        }

        private int height() {
            return bottom - top + FlowDiagram.NODE_HEIGHT + BOX_HEADER + BOX_PADDING;
        }

        private FlowDiagram.Box toBox() {
            return new FlowDiagram.Box(name, x, y, width(), height(), caller != null, opaque);
        }
    }

    private static final class Node {
        private final String id;
        private final @Nullable PathStep step;
        private final int hiddenSteps;
        private final Box box;
        private final int column;
        private final boolean opaque;
        private int centerY;

        private Node(String id, @Nullable PathStep step, int hiddenSteps, Box box, int column, boolean opaque) {
            this.id = id;
            this.step = step;
            this.hiddenSteps = hiddenSteps;
            this.box = box;
            this.column = column;
            this.opaque = opaque;
        }

        private void setCenter(int y) {
            centerY = y;
            box.top = Math.min(box.top, y);
            box.bottom = Math.max(box.bottom, y);
        }

        private int x() {
            return box.x + BOX_PADDING + column * (FlowDiagram.NODE_WIDTH + COLUMN_GAP);
        }

        private String wireId() {
            return "w-" + id;
        }

        private boolean isFailed() {
            return step != null && step.isFailed();
        }

        private String label() {
            return step == null ? hiddenSteps + " more steps" : step.name();
        }

        private FlowDiagram.Node toNode() {
            return new FlowDiagram.Node(id, step, hiddenSteps, x(), centerY - FlowDiagram.NODE_HEIGHT / 2, opaque);
        }
    }

    /** From caller to callee; {@code call} is set when the line leaves the box. */
    private record Wire(Node from, Node to, @Nullable PathStep call, boolean labelled) {

        private boolean isFailed() {
            return call == null ? to.isFailed() : call.isFailed();
        }

        private FlowDiagram.Wire toLine() {
            int x = from.x() + FlowDiagram.NODE_WIDTH;
            int y = from.centerY;
            int bend = x + COLUMN_GAP - 2;
            String path = line(
                    "M%d %dC%d %d %d %d %d %dL%d %d",
                    x, y, x + 22, y, x + 8, to.centerY, bend, to.centerY, to.x(), to.centerY);
            Point label = labelled ? new Point(to.box.x - NETWORK_GAP / 2, to.centerY - 5) : null;
            return new FlowDiagram.Wire(to.wireId(), path, call, label, isFailed());
        }
    }
}

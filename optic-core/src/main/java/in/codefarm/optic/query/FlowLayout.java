package in.codefarm.optic.query;

import in.codefarm.optic.query.FlowDiagram.Hop;
import in.codefarm.optic.query.FlowDiagram.Point;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Places a {@link RequestPath} from left to right: callees to the right of their caller, calls of one component from
 * top to bottom in call order, every service in a box of its own that is either open or closed. Every step without
 * callees gets its own row, so neither boxes nor steps can overlap. Services that don't fit continue in a further band
 * below (LLD §19.7). One instance is one attempt with a given step size.
 */
final class FlowLayout {

    static final int MAX_STEPS = 30;

    private static final int BOX_PADDING = 14;
    private static final int BOX_HEADER = 34;
    private static final int NETWORK_GAP = 88;
    private static final int LEFT = 104;
    private static final int MARGIN = 8;
    // Room for a step with the header and padding of its own box, plus a gap to the next one.
    private static final int ROW = FlowDiagram.NODE_HEIGHT + BOX_HEADER + BOX_PADDING + 12;
    private static final int MARK_X = 43;
    private static final int MARK_EDGE = 60;
    private static final int MARK_OFFSET = 40;
    private static final int MARK_SPACE = 90;
    private static final String END_WIRE = "w-end";

    // Lines into the next band run through the gap above it, side by side.
    private static final int BAND_LEFT = 56;
    private static final int BAND_GAP = 46;
    private static final int LABEL_SPACE = 34;
    private static final int LANE = 7;
    private static final int LANES = 4;
    private static final int TURN = 14;
    private static final int WRAP_MARGIN = TURN + LANE * LANES;

    private final RequestPath path;
    private final Set<String> open;
    private final Set<Integer> hidden;
    private final Size size;
    private final int limit;
    private final List<Box> boxes = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final List<Wire> wires = new ArrayList<>();
    private final List<Spot> entries = new ArrayList<>();
    private final List<Hop> hops = new ArrayList<>();
    private List<Later> later = new ArrayList<>();
    private int nextTop;
    private boolean wrapped;
    private int hiddenSteps;

    private FlowLayout(RequestPath path, Set<String> open, Set<Integer> hidden, Size size, int limit) {
        this.path = path;
        this.open = open;
        this.hidden = hidden;
        this.size = size;
        this.limit = limit;
    }

    static FlowDiagram diagram(RequestPath path, FlowOptions options) {
        Set<Integer> hidden = options.all() ? Set.of() : hiddenSteps(path);
        Set<String> all = path.visits().stream().map(ServiceVisit::id).collect(Collectors.toSet());
        Set<String> open = switch (options.open().choice()) {
            case ALL -> all;
            case SELECTED -> options.open().ids().stream().filter(all::contains).collect(Collectors.toSet());
            case AUTOMATIC -> automaticallyOpen(path, all, hidden, options.width());
        };
        return best(path, open, hidden, options.width()).toDiagram(all, options);
    }

    private static Set<String> automaticallyOpen(
            RequestPath path, Set<String> all, Set<Integer> hidden, int available) {
        if (all.size() == 1 || new FlowLayout(path, all, hidden, Size.NORMAL, available).fitsInOneBand(available)) {
            return all;
        }
        return Set.of(path.mainVisit().id());
    }

    /** Smaller steps first, then further bands; the smallest steps if nothing fits. */
    private static FlowLayout best(RequestPath path, Set<String> open, Set<Integer> hidden, int available) {
        for (Size size : List.of(Size.NORMAL, Size.COMPACT)) {
            var layout = new FlowLayout(path, open, hidden, size, available);
            if (layout.fitsInOneBand(available)) {
                return layout;
            }
        }
        FlowLayout layout = null;
        for (Size size : Size.values()) {
            layout = new FlowLayout(path, open, hidden, size, available - WRAP_MARGIN);
            layout.place();
            if (layout.width() <= available) {
                return layout;
            }
        }
        return layout;
    }

    private boolean fitsInOneBand(int available) {
        place();
        return !wrapped && width() <= available;
    }

    private void place() {
        for (ServiceVisit visit : path.visits()) {
            if (visit.call() == null) {
                entries.addAll(placeService(new Target(null, visit), null, LEFT));
            }
        }
        nextTop = Math.max(nextTop, entries.getLast().centerY + MARK_OFFSET + MARK_SPACE - BAND_GAP);
        while (!later.isEmpty()) {
            wrapped = true;
            placeBand();
        }
        position();
    }

    private void placeBand() {
        List<Later> band = later;
        later = new ArrayList<>();
        boolean several = band.size() > 1;
        int top = nextTop + BAND_GAP + (several ? LABEL_SPACE + band.size() * LANE : 0);
        int x = BAND_LEFT + (several ? LANES * LANE : 0);
        nextTop = top;
        for (int i = 0; i < band.size(); i++) {
            Later call = band.get(i);
            if (i > 0) {
                nextTop += LABEL_SPACE;
            }
            int gutter = several ? top - LABEL_SPACE - 8 - i * LANE : top - TURN;
            int lane = i % LANES * LANE;
            int turn = freeColumn(call.from, gutter) + TURN + lane;
            List<Spot> reached = placeService(call.target, call.from.box, x);
            Integer labelY = several ? null : gutter - 3;
            for (Spot spot : reached) {
                boolean first = spot == reached.getFirst();
                var detour = new Detour(turn, gutter, x - TURN - lane, labelY);
                wires.add(new Wire(call.from, spot, call.target.call, first && call.first, detour));
            }
        }
    }

    /** Right of the calling box and of everything the line passes on its way down. */
    private int freeColumn(Spot from, int gutter) {
        int right = from.box.right();
        for (Box box : boxes) {
            if (box.bottom > from.centerY && box.top < gutter) {
                right = Math.max(right, box.right());
            }
        }
        return right;
    }

    /** Returns where a call enters the box: the box itself if it is closed, else its first steps. */
    private List<Spot> placeService(Target target, @Nullable Box caller, int x) {
        var box = new Box(target, caller, x, isOpen(target), widthOf(target));
        boxes.add(box);
        if (!box.open) {
            var spot = new Spot("b" + target.step().index(), box, x + box.width);
            List<Spot> called = target.visit == null ? List.of() : placeCalls(spot, targets(target.visit.calls()));
            spot.setCenter(called.isEmpty() ? nextRow() : middle(called));
            box.spot = spot;
            return List.of(spot);
        }
        return items(firstSteps(target.visit)).stream()
                .map(item -> (Spot) place(item, box, 0))
                .toList();
    }

    private Node place(Item item, Box box, int column) {
        PathStep step = item.step;
        Node node = new Node(
                step == null ? "m" + nodes.size() : "n" + step.index(),
                item,
                box,
                box.x + BOX_PADDING + column * (size.nodeWidth + size.gap),
                size.nodeWidth);
        nodes.add(node);
        List<Spot> callees = new ArrayList<>();
        if (step == null) {
            hiddenSteps += item.hiddenSteps;
        } else {
            if (step.isNetworkCall() && hasServer(step)) {
                // Only without a stored caller; the trace may still be arriving.
                callees.addAll(placeCalls(node, targets(List.of(step))));
            }
            for (Item below : items(localSteps(step))) {
                if (below.step != null && below.step.isNetworkCall()) {
                    callees.addAll(placeCalls(node, targets(List.of(below.step))));
                    continue;
                }
                Node callee = place(below, box, column + 1);
                wires.add(new Wire(node, callee, null, false, null));
                callees.add(callee);
            }
        }
        node.setCenter(callees.isEmpty() ? nextRow() : middle(callees));
        return node;
    }

    private List<Spot> placeCalls(Spot from, List<Target> targets) {
        boolean deferred = !callsFit(from.box);
        List<Spot> reached = new ArrayList<>();
        PathStep previous = null;
        for (Target target : targets) {
            boolean first = target.call != previous;
            previous = target.call;
            if (deferred) {
                later.add(new Later(from, target, first));
                continue;
            }
            List<Spot> spots = placeService(target, from.box, from.box.right() + NETWORK_GAP);
            for (Spot spot : spots) {
                wires.add(new Wire(from, spot, target.call, first && spot == spots.getFirst(), null));
            }
            reached.addAll(spots);
        }
        return reached;
    }

    /** All calls of one box continue below if one of them must, which keeps the space right of the box free. */
    private boolean callsFit(Box from) {
        if (from.wraps == null) {
            from.wraps = targets(from.target.visit.calls()).stream()
                    .anyMatch(target -> from.right() + NETWORK_GAP + widthOf(target) > limit);
        }
        return !from.wraps;
    }

    /** The services behind the calls; a call without a known service stands for itself. */
    private List<Target> targets(List<PathStep> calls) {
        List<Target> targets = new ArrayList<>();
        for (PathStep call : calls) {
            List<Target> known = path.visits().stream()
                    .filter(visit -> call.equals(visit.call()))
                    .map(visit -> new Target(call, visit))
                    .toList();
            targets.addAll(known.isEmpty() ? List.of(new Target(call, null)) : known);
        }
        return targets;
    }

    private boolean isOpen(Target target) {
        return target.visit != null && open.contains(target.visit.id());
    }

    private int widthOf(Target target) {
        if (!isOpen(target)) {
            return FlowDiagram.CLOSED_WIDTH;
        }
        int columns = columns(items(firstSteps(target.visit)));
        return columns * size.nodeWidth + (columns - 1) * size.gap + 2 * BOX_PADDING;
    }

    private int columns(List<Item> items) {
        int columns = 0;
        for (Item item : items) {
            boolean elsewhere = item.step != null
                    && item.step.isNetworkCall()
                    && !path.roots().contains(item.step);
            if (!elsewhere) {
                columns = Math.max(columns, 1 + (item.step == null ? 0 : columns(items(localSteps(item.step)))));
            }
        }
        return columns;
    }

    /**
     * The HTTP request is the box itself; its callees are the first steps inside.
     *
     * <p>DECISION: a request that makes network calls itself, or has no steps, is drawn as a step. Otherwise its calls
     * would have no caller in the diagram, for example with component spans switched off.
     */
    private static List<PathStep> firstSteps(ServiceVisit visit) {
        PathStep entry = visit.entry();
        boolean isBox = entry.type() == StepType.SERVER
                && !entry.children().isEmpty()
                && entry.children().stream().noneMatch(PathStep::isNetworkCall);
        return isBox ? entry.children() : List.of(entry);
    }

    private static boolean hasServer(PathStep call) {
        return call.children().stream().anyMatch(child -> child.type() == StepType.SERVER);
    }

    /** Steps called by this one, without what another service did. */
    private static List<PathStep> localSteps(PathStep step) {
        return step.isNetworkCall()
                ? step.children().stream()
                        .filter(child -> child.type() != StepType.SERVER)
                        .toList()
                : step.children();
    }

    /** Steps to draw below one caller; neighbours that are left out share a placeholder. */
    private List<Item> items(List<PathStep> callees) {
        List<Item> items = new ArrayList<>();
        int leftOut = 0;
        int firstLeftOut = 0;
        for (PathStep callee : besidesNetworkCalls(callees)) {
            if (hidden.contains(callee.index())) {
                if (leftOut == 0) {
                    firstLeftOut = callee.index();
                }
                leftOut += sizeOf(callee);
                continue;
            }
            if (leftOut > 0) {
                items.add(new Item(null, leftOut, firstLeftOut));
                leftOut = 0;
            }
            items.add(new Item(callee, 0, callee.index()));
        }
        if (leftOut > 0) {
            items.add(new Item(null, leftOut, firstLeftOut));
        }
        return items;
    }

    /** Local steps inside a network call, such as a request interceptor, are drawn next to it. */
    private List<PathStep> besidesNetworkCalls(List<PathStep> callees) {
        List<PathStep> result = new ArrayList<>();
        for (PathStep callee : callees) {
            result.add(callee);
            if (callee.isNetworkCall() && !path.roots().contains(callee)) {
                result.addAll(besidesNetworkCalls(localSteps(callee)));
            }
        }
        return result;
    }

    private static int sizeOf(PathStep step) {
        return 1 + step.children().stream().mapToInt(FlowLayout::sizeOf).sum();
    }

    /** In a large service only the branches that hold its slowest step, a failure or a call to a known service stay. */
    private static Set<Integer> hiddenSteps(RequestPath path) {
        Set<Integer> hidden = new HashSet<>();
        for (ServiceVisit visit : path.visits()) {
            List<PathStep> own = new ArrayList<>(visit.steps());
            own.addAll(visit.calls());
            if (own.size() <= MAX_STEPS) {
                continue;
            }
            Set<Integer> kept = new HashSet<>();
            own.stream().max(Comparator.comparing(PathStep::ownTime)).ifPresent(slowest -> kept.add(slowest.index()));
            // Callees have higher indexes than their callers, so going backwards sees them first.
            own.sort(Comparator.comparing(PathStep::index).reversed());
            for (PathStep step : own) {
                if (step.isFailed()
                        || (step.isNetworkCall() && hasServer(step))
                        || step.children().stream().anyMatch(child -> kept.contains(child.index()))) {
                    kept.add(step.index());
                }
            }
            own.stream()
                    .map(PathStep::index)
                    .filter(index -> !kept.contains(index))
                    .forEach(hidden::add);
        }
        return hidden;
    }

    private static int middle(List<? extends Spot> spots) {
        return (spots.getFirst().centerY + spots.getLast().centerY) / 2;
    }

    private int nextRow() {
        nextTop += ROW;
        return nextTop - ROW / 2;
    }

    /** Moves everything so that the diagram starts at the top edge. */
    private void position() {
        int top = Math.min(
                        boxes.stream().mapToInt(box -> box.top).min().orElse(0),
                        entries.getFirst().centerY - MARK_SPACE + BOX_PADDING)
                - 2;
        boxes.forEach(box -> {
            box.top -= top;
            box.bottom -= top;
            if (box.spot != null) {
                box.spot.centerY -= top;
            }
        });
        nodes.forEach(node -> node.centerY -= top);
        wires.forEach(wire -> {
            if (wire.detour != null) {
                wire.detour.moveUp(top);
            }
        });
    }

    private int width() {
        int right = boxes.stream().mapToInt(Box::right).max().orElse(0);
        for (Wire wire : wires) {
            if (wire.detour != null) {
                right = Math.max(right, wire.detour.turn);
            }
        }
        return right + MARGIN;
    }

    private FlowDiagram toDiagram(Set<String> all, FlowOptions options) {
        addHops();
        Point start = new Point(MARK_X, entries.getFirst().centerY - MARK_OFFSET);
        Point end = new Point(MARK_X, entries.getLast().centerY + MARK_OFFSET);
        List<FlowDiagram.Wire> lines = new ArrayList<>();
        entries.forEach(entry -> lines.add(entryWire(entry, start)));
        wires.forEach(wire -> lines.add(wire.toLine()));
        lines.add(endWire(end));
        int bottom = boxes.stream().mapToInt(box -> box.bottom).max().orElse(0);
        OpenServices opened = OpenServices.only(open);
        return new FlowDiagram(
                width(),
                Math.max(bottom, end.y() + MARK_SPACE - MARK_OFFSET) + MARGIN,
                boxes.stream().map(box -> box.toBox(opened)).toList(),
                nodes.stream().map(Node::toNode).toList(),
                lines,
                start,
                end,
                path.roots().getFirst().isFailed(),
                hops,
                hiddenSteps,
                options,
                open.containsAll(all),
                wrapped || size != Size.NORMAL || !open.containsAll(all));
    }

    private FlowDiagram.Wire entryWire(Spot entry, Point start) {
        int y = entry.centerY - 9;
        String line = line("M%d %dC80 %d 80 %d %d %d", MARK_EDGE, start.y(), start.y(), y, entry.left(), y);
        return new FlowDiagram.Wire(entry.wireId(), line, null, null, false);
    }

    private FlowDiagram.Wire endWire(Point end) {
        Spot last = entries.getLast();
        int y = last.centerY + 9;
        String line = line("M%d %dC80 %d 80 %d %d %d", last.left(), y, y, end.y(), MARK_EDGE, end.y());
        return new FlowDiagram.Wire(
                END_WIRE,
                line,
                null,
                null,
                last.isFailed() || path.roots().getFirst().isFailed());
    }

    private void addHops() {
        Map<Spot, List<Wire>> outgoing = new HashMap<>();
        wires.forEach(wire ->
                outgoing.computeIfAbsent(wire.from, from -> new ArrayList<>()).add(wire));
        for (Spot entry : entries) {
            boolean first = entry == entries.getFirst();
            boolean last = entry == entries.getLast();
            hops.add(new Hop(
                    entry.wireId(),
                    entry.id,
                    false,
                    false,
                    false,
                    (first ? "The request arrives at " : "Next comes ") + entry.label()));
            follow(entry, outgoing);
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

    private void follow(Spot caller, Map<Spot, List<Wire>> outgoing) {
        List<Wire> calls = new ArrayList<>(outgoing.getOrDefault(caller, List.of()));
        // Calls that continue in a further band were placed last.
        calls.sort(Comparator.comparingInt(Wire::order));
        for (Wire wire : calls) {
            Spot callee = wire.to;
            boolean network = wire.call != null;
            hops.add(new Hop(callee.wireId(), callee.id, false, network, false, caption(caller, wire)));
            follow(callee, outgoing);
            boolean failed = wire.isFailed();
            hops.add(new Hop(callee.wireId(), caller.id, true, network, failed, failed ? errorCaption(caller) : null));
        }
    }

    private static String caption(Spot caller, Wire wire) {
        PathStep call = wire.call;
        if (call != null) {
            return caller.label() + " calls " + wire.to.box.name() + " over the network" + times(call);
        }
        PathStep callee = wire.to.step();
        return callee == null
                ? caller.label() + " runs " + wire.to.label() + ", not shown here"
                : caller.label() + " calls " + callee.name() + times(callee);
    }

    private static String times(PathStep step) {
        return step.isRepeated() ? ", " + step.calls() + " times" : "";
    }

    private static String errorCaption(Spot caller) {
        return caller.label() + (caller.isFailed() ? " passes the error on" : " handles the error and carries on");
    }

    private static String line(String format, Object... values) {
        return String.format(Locale.ROOT, format, values);
    }

    /** Width of the steps and the space between them. */
    private enum Size {
        NORMAL(FlowDiagram.NODE_WIDTH, 32),
        COMPACT(120, 20),
        SMALL(106, 18),
        SMALLEST(92, 14);

        private final int nodeWidth;
        private final int gap;

        Size(int nodeWidth, int gap) {
            this.nodeWidth = nodeWidth;
            this.gap = gap;
        }
    }

    /** A step to draw, or a number of steps left out, of which {@code index} is the first. */
    private record Item(@Nullable PathStep step, int hiddenSteps, int index) {}

    /** A box to draw: a service, or a call to one that reported nothing. */
    private record Target(@Nullable PathStep call, @Nullable ServiceVisit visit) {

        private PathStep step() {
            return visit == null ? call : visit.entry();
        }
    }

    /** A call that continues in the next band. */
    private record Later(Spot from, Target target, boolean first) {}

    private static final class Box {

        private final Target target;
        private final @Nullable Box caller;
        private final int x;
        private final boolean open;
        private final int width;
        private int top = Integer.MAX_VALUE;
        private int bottom = Integer.MIN_VALUE;
        private @Nullable Spot spot;
        private @Nullable Boolean wraps;

        private Box(Target target, @Nullable Box caller, int x, boolean open, int width) {
            this.target = target;
            this.caller = caller;
            this.x = x;
            this.open = open;
            this.width = width;
        }

        private int right() {
            return x + width;
        }

        private void include(int centerY) {
            int above = open ? FlowDiagram.NODE_HEIGHT / 2 + BOX_HEADER : FlowDiagram.CLOSED_HEIGHT / 2;
            int below = open ? FlowDiagram.NODE_HEIGHT / 2 + BOX_PADDING : FlowDiagram.CLOSED_HEIGHT / 2;
            top = Math.min(top, centerY - above);
            bottom = Math.max(bottom, centerY + below);
        }

        private String name() {
            if (target.visit != null) {
                return target.visit.name();
            }
            PathStep call = target.step();
            return call.target() == null ? call.name() : call.target();
        }

        private FlowDiagram.Box toBox(OpenServices opened) {
            return new FlowDiagram.Box(
                    target.step().spanId(),
                    spot == null ? null : spot.id,
                    name(),
                    x,
                    top,
                    width,
                    bottom - top,
                    caller != null,
                    open,
                    target.visit,
                    target.visit == null ? target.call : null,
                    target.visit == null ? opened : opened.toggled(target.visit.id()));
        }
    }

    /** Where lines start and end: a closed box or a step. */
    private static class Spot {

        final String id;
        final Box box;
        final int right;
        int centerY;

        Spot(String id, Box box, int right) {
            this.id = id;
            this.box = box;
            this.right = right;
        }

        void setCenter(int y) {
            centerY = y;
            box.include(y);
        }

        String wireId() {
            return "w-" + id;
        }

        @Nullable
        PathStep step() {
            return box.target.step();
        }

        int index() {
            return box.target.step().index();
        }

        int left() {
            return box.x;
        }

        String label() {
            return box.name();
        }

        boolean isFailed() {
            PathStep step = step();
            return step != null && step.isFailed();
        }
    }

    private static final class Node extends Spot {

        private final Item item;
        private final int x;
        private final int width;

        private Node(String id, Item item, Box box, int x, int width) {
            super(id, box, x + width);
            this.item = item;
            this.x = x;
            this.width = width;
        }

        @Override
        @Nullable
        PathStep step() {
            return item.step;
        }

        @Override
        int index() {
            return item.index;
        }

        @Override
        int left() {
            return x;
        }

        @Override
        String label() {
            return item.step == null ? item.hiddenSteps + " more steps" : item.step.name();
        }

        private FlowDiagram.Node toNode() {
            return new FlowDiagram.Node(
                    id, item.step, item.hiddenSteps, x, centerY - FlowDiagram.NODE_HEIGHT / 2, width);
        }
    }

    /** The way of a line into a further band: right, down, back to the left above the band, down, and in. */
    private static final class Detour {

        private final int turn;
        private final int lane;
        private final @Nullable Integer labelY;
        private int gutter;
        private int movedUp;

        private Detour(int turn, int gutter, int lane, @Nullable Integer labelY) {
            this.turn = turn;
            this.gutter = gutter;
            this.lane = lane;
            this.labelY = labelY;
        }

        private void moveUp(int by) {
            gutter -= by;
            movedUp += by;
        }

        private int labelY(Box box) {
            return labelY == null ? box.top - 1 : labelY - movedUp;
        }
    }

    /** From caller to callee; {@code call} is set when the line leaves the box. */
    private final class Wire {

        private final Spot from;
        private final Spot to;
        private final @Nullable PathStep call;
        private final boolean labelled;
        private final @Nullable Detour detour;

        private Wire(Spot from, Spot to, @Nullable PathStep call, boolean labelled, @Nullable Detour detour) {
            this.from = from;
            this.to = to;
            this.call = call;
            this.labelled = labelled;
            this.detour = detour;
        }

        private int order() {
            return call == null ? to.index() : call.index();
        }

        private boolean isFailed() {
            return call == null ? to.isFailed() : call.isFailed();
        }

        private FlowDiagram.Wire toLine() {
            return new FlowDiagram.Wire(to.wireId(), way(), call, labelled ? label() : null, isFailed());
        }

        private String way() {
            int x = from.right;
            int y = from.centerY;
            if (detour != null) {
                return line(
                        "M%d %dH%dV%dH%dV%dH%d", x, y, detour.turn, detour.gutter, detour.lane, to.centerY, to.left());
            }
            int bend = x + size.gap;
            return line(
                    "M%d %dC%d %d %d %d %d %dL%d %d",
                    x,
                    y,
                    x + size.gap * 2 / 3,
                    y,
                    x + size.gap / 3,
                    to.centerY,
                    bend,
                    to.centerY,
                    to.left(),
                    to.centerY);
        }

        private Point label() {
            return detour == null
                    ? new Point(to.box.x - NETWORK_GAP / 2, to.centerY - 5)
                    : new Point(to.box.x + 62, detour.labelY(to.box));
        }
    }
}

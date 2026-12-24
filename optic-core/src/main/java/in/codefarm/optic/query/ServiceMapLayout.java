package in.codefarm.optic.query;

import in.codefarm.optic.query.ServiceMapDiagram.Box;
import in.codefarm.optic.query.ServiceMapDiagram.Label;
import in.codefarm.optic.query.ServiceMapDiagram.Line;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Draws callers left of what they call, in columns. A line that passes a column gets a lane of its own between the
 * boxes, so lines never run through a box. Lines to the same service share their lanes. Positions depend on names
 * only, not on numbers, so the picture stays the same while the map refreshes (LLD §20.8a).
 */
final class ServiceMapLayout {

    private static final int BOX_HEIGHT = 48;
    private static final int LANE_HEIGHT = 10;
    private static final int BOX_SPACE = 16;
    private static final int LANE_SPACE = 8;
    private static final int MARGIN = 4;
    private static final int MAX_GAP = 190;
    private static final int ARROW = 8;

    private static final int ORDER_ROUNDS = 24;
    // Counting crossings compares every line with every other one.
    private static final int MANY_LINKS = 400;
    private static final int ORDER_ROUNDS_MANY = 6;
    private static final int PLACE_ROUNDS = 31;
    private static final int LAST_PLACE_ROUNDS = 25;

    // More labels than this only cover the lines; the selected connections always have theirs.
    private static final int MAX_LABELLED = 16;
    private static final int MIN_LABEL_GAP = 64;
    private static final int LABEL_CHAR_WIDTH = 7;
    private static final int LABEL_PADDING = 12;
    private static final int LABEL_HALF_HEIGHT = 17;
    private static final double[] LABEL_POSITIONS = {.5, .62, .38, .72, .28};

    private final ServiceMap map;
    private final ServiceMapOptions options;
    private final List<Way> ways;
    private final Map<String, Stop> stops = new HashMap<>();
    private final List<List<Stop>> columns = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private int boxWidth;
    private double gap;

    private ServiceMapLayout(ServiceMap map, ServiceMapOptions options) {
        this.map = map;
        this.options = options;
        this.ways = ways(map);
    }

    static ServiceMapDiagram diagram(ServiceMap map, ServiceMapOptions options) {
        String focus = options.focus();
        ServiceMap shown = focus == null ? map : map.around(focus);
        if (shown.connections().isEmpty()) {
            return new ServiceMapDiagram(options.width(), 0, List.of(), List.of(), List.of());
        }
        return new ServiceMapLayout(shown, options).draw();
    }

    private ServiceMapDiagram draw() {
        Map<String, Integer> levels = levels();
        int count = Collections.max(levels.values()) + 1;
        chooseSize(count);
        for (int i = 0; i < count; i++) {
            columns.add(new ArrayList<>());
        }
        map.services().forEach(name -> stop(name, levels.get(name), false));
        ways.forEach(way -> addStops(way, levels));
        orderColumns();
        placeColumns();
        return toDiagram(count);
    }

    /** Every connection from left to right; calls that lead back to a caller are drawn right to left. */
    private static List<Way> ways(ServiceMap map) {
        Map<String, List<ServiceConnection>> calls = map.connections().stream()
                .sorted(Comparator.comparing(ServiceConnection::called))
                .collect(Collectors.groupingBy(ServiceConnection::caller));
        Set<ServiceConnection> back = new HashSet<>();
        Set<String> active = new HashSet<>();
        Set<String> done = new HashSet<>();
        Set<String> called =
                map.connections().stream().map(ServiceConnection::called).collect(Collectors.toSet());
        map.services().stream()
                .sorted(Comparator.comparing(called::contains))
                .forEach(name -> findCallsBack(name, calls, active, done, back));
        return map.connections().stream()
                .map(connection -> new Way(connection, back.contains(connection)))
                .toList();
    }

    private static void findCallsBack(
            String name,
            Map<String, List<ServiceConnection>> calls,
            Set<String> active,
            Set<String> done,
            Set<ServiceConnection> back) {
        if (done.contains(name)) {
            return;
        }
        active.add(name);
        for (ServiceConnection call : calls.getOrDefault(name, List.of())) {
            if (active.contains(call.called())) {
                back.add(call);
            } else {
                findCallsBack(call.called(), calls, active, done, back);
            }
        }
        active.remove(name);
        done.add(name);
    }

    private Map<String, Integer> levels() {
        Map<String, Integer> levels = new HashMap<>();
        map.services().forEach(name -> levels.put(name, 0));
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Way way : ways) {
                int next = levels.get(way.from()) + 1;
                if (levels.get(way.to()) < next) {
                    levels.put(way.to(), next);
                    changed = true;
                }
            }
        }
        // Entry points stand next to what they call.
        Set<String> reached = ways.stream().map(Way::to).collect(Collectors.toSet());
        for (String name : map.services()) {
            if (!reached.contains(name)) {
                ways.stream()
                        .filter(way -> way.from().equals(name))
                        .mapToInt(way -> levels.get(way.to()))
                        .min()
                        .ifPresent(nearest -> levels.put(name, nearest - 1));
            }
        }
        return levels;
    }

    private void chooseSize(int count) {
        Size size = Size.SMALLEST;
        for (Size candidate : Size.values()) {
            if (count * candidate.boxWidth + (count - 1) * candidate.gap <= options.width()) {
                size = candidate;
                break;
            }
        }
        boxWidth = size.boxWidth;
        gap = count == 1
                ? size.gap
                : Math.clamp((options.width() - (double) count * boxWidth) / (count - 1), size.gap, MAX_GAP);
    }

    private Stop stop(String key, int level, boolean lane) {
        return stops.computeIfAbsent(key, name -> {
            var stop = new Stop(name, level, lane);
            columns.get(level).add(stop);
            return stop;
        });
    }

    private void addStops(Way way, Map<String, Integer> levels) {
        Stop previous = stops.get(way.from());
        way.stops.add(previous);
        int last = levels.get(way.to());
        for (int level = previous.level + 1; level <= last; level++) {
            Stop next = level == last ? stops.get(way.to()) : stop("lane " + level + " to " + way.to(), level, true);
            if (!previous.right.contains(next)) {
                previous.right.add(next);
                next.left.add(previous);
                links.add(new Link(previous, next));
            }
            way.stops.add(next);
            previous = next;
        }
    }

    /** Sorts every column by the average position of its neighbours and keeps the order with the fewest crossings. */
    private void orderColumns() {
        number();
        long fewest = crossings();
        List<List<Stop>> best = copyOfColumns();
        int rounds = links.size() > MANY_LINKS ? ORDER_ROUNDS_MANY : ORDER_ROUNDS;
        for (int round = 0; round < rounds && fewest > 0; round++) {
            boolean leftwards = round % 2 == 1;
            for (List<Stop> column : leftwards ? columns.reversed() : columns) {
                column.forEach(stop -> stop.wanted =
                        average(leftwards ? stop.right : stop.left, neighbour -> (double) neighbour.index, stop.index));
                column.sort(Comparator.comparingDouble(stop -> stop.wanted));
                number(column);
            }
            long now = crossings();
            if (now < fewest) {
                fewest = now;
                best = copyOfColumns();
            }
        }
        columns.clear();
        columns.addAll(best);
        number();
    }

    private void number() {
        columns.forEach(ServiceMapLayout::number);
    }

    private static void number(List<Stop> column) {
        for (int i = 0; i < column.size(); i++) {
            column.get(i).index = i;
        }
    }

    private List<List<Stop>> copyOfColumns() {
        return columns.stream()
                .map(column -> (List<Stop>) new ArrayList<>(column))
                .toList();
    }

    private long crossings() {
        long crossings = 0;
        for (int i = 0; i < links.size(); i++) {
            for (int j = i + 1; j < links.size(); j++) {
                if (links.get(i).crosses(links.get(j))) {
                    crossings++;
                }
            }
        }
        return crossings;
    }

    /** Moves boxes towards their neighbours while keeping their order and distance. */
    private void placeColumns() {
        for (List<Stop> column : columns) {
            for (int i = 1; i < column.size(); i++) {
                column.get(i).y = column.get(i - 1).y + column.get(i - 1).distanceTo(column.get(i));
            }
        }
        for (int round = 0; round < PLACE_ROUNDS; round++) {
            boolean leftwards = round % 2 == 1;
            boolean bothSides = round >= LAST_PLACE_ROUNDS;
            for (List<Stop> column : leftwards ? columns.reversed() : columns) {
                for (Stop stop : column) {
                    List<Stop> neighbours = bothSides ? stop.neighbours() : leftwards ? stop.right : stop.left;
                    stop.wanted = average(neighbours, neighbour -> neighbour.y, stop.y);
                }
                place(column);
            }
        }
        double top = stops.values().stream().mapToDouble(Stop::top).min().orElse(0) - MARGIN;
        stops.values().forEach(stop -> stop.y -= top);
    }

    /** The middle between pushing everything down from the top and up from the bottom. */
    private static void place(List<Stop> column) {
        double[] down = new double[column.size()];
        double[] up = new double[column.size()];
        for (int i = 0; i < down.length; i++) {
            Stop stop = column.get(i);
            down[i] = i == 0
                    ? stop.wanted
                    : Math.max(stop.wanted, down[i - 1] + column.get(i - 1).distanceTo(stop));
        }
        for (int i = up.length - 1; i >= 0; i--) {
            Stop stop = column.get(i);
            up[i] = i == up.length - 1
                    ? stop.wanted
                    : Math.min(stop.wanted, up[i + 1] - stop.distanceTo(column.get(i + 1)));
        }
        for (int i = 0; i < down.length; i++) {
            column.get(i).y = (down[i] + up[i]) / 2;
        }
    }

    private static double average(List<Stop> stops, Function<Stop, Double> value, double otherwise) {
        return stops.stream().mapToDouble(value::apply).average().orElse(otherwise);
    }

    private ServiceMapDiagram toDiagram(int count) {
        ServiceMapSelection selection = options.selection();
        List<Box> boxes = map.services().stream()
                .map(stops::get)
                .map(stop ->
                        new Box(stop.key, round(x(stop)), round(stop.top()), boxWidth, BOX_HEIGHT, isFaded(stop.key)))
                .toList();
        double most = map.connections().stream()
                .mapToLong(ServiceConnection::calls)
                .max()
                .orElse(1);
        List<Line> lines = ways.stream()
                .sorted(Comparator.comparing((Way way) -> selection.highlights(way.connection))
                        .thenComparing(way -> way.connection.isFailing()))
                .map(way -> line(way, most))
                .toList();
        double bottom = stops.values().stream()
                .mapToDouble(stop -> stop.top() + stop.height())
                .max()
                .orElse(0);
        return new ServiceMapDiagram(
                round(count * boxWidth + (count - 1) * gap), round(bottom) + MARGIN, boxes, lines, labels());
    }

    private boolean isFaded(String service) {
        ServiceMapSelection selection = options.selection();
        return !selection.isEmpty()
                && !selection.isService(service)
                && map.connections().stream()
                        .noneMatch(connection -> connection.touches(service) && selection.highlights(connection));
    }

    private double x(Stop stop) {
        return stop.level * (boxWidth + gap);
    }

    private Line line(Way way, double most) {
        double share = Math.log1p(way.connection.calls()) / Math.log1p(most);
        double thickness = 1.4 + 3.6 * share;
        StringBuilder path = new StringBuilder();
        for (int i = 0; i < way.stops.size() - 1; i++) {
            path.append(i == 0 ? "M" : "L").append(curve(way, i).toPath());
        }
        // The arrow head covers the end of the line at the called service.
        Stop called = way.back ? way.stops.getFirst() : way.stops.getLast();
        double tip = way.back ? x(called) + boxWidth + 1 : x(called) - 1;
        double base = way.back ? tip + ARROW + 2 : tip - ARROW - 2;
        double half = 4 + thickness;
        return new Line(
                way.connection,
                path.toString(),
                format("M%.1f %.1fL%.1f %.1fL%.1f %.1fZ", tip, called.y, base, called.y - half, base, called.y + half),
                format("%.1f", thickness),
                !options.selection().isEmpty() && !options.selection().highlights(way.connection));
    }

    /** The part of a line between two neighbouring columns. */
    private Curve curve(Way way, int index) {
        Stop from = way.stops.get(index);
        Stop to = way.stops.get(index + 1);
        boolean arrowAtStart = way.back && index == 0;
        boolean arrowAtEnd = !way.back && index == way.stops.size() - 2;
        return new Curve(
                x(from) + boxWidth + (arrowAtStart ? ARROW : 0), from.y, x(to) - (arrowAtEnd ? ARROW : 0), to.y);
    }

    private List<Label> labels() {
        ServiceMapSelection selection = options.selection();
        boolean crowded = map.connections().size() > MAX_LABELLED || gap < MIN_LABEL_GAP;
        List<Label> labels = new ArrayList<>();
        List<Area> taken = new ArrayList<>();
        ways.stream()
                .filter(way -> selection.isEmpty()
                        ? !crowded || way.connection.isFailing()
                        : selection.highlights(way.connection))
                .sorted(Comparator.comparing((Way way) -> way.connection.isFailing())
                        .thenComparingLong(way -> way.connection.calls())
                        .reversed())
                .forEach(way -> {
                    Label label = label(way, taken);
                    if (label != null) {
                        labels.add(label);
                    }
                });
        return labels;
    }

    private @Nullable Label label(Way way, List<Area> taken) {
        Curve curve = curve(way, way.back ? 0 : way.stops.size() - 2);
        double half = labelWidth(way.connection) / 2.0;
        for (double position : LABEL_POSITIONS) {
            double x = curve.xAt(position);
            double y = curve.yAt(position);
            var area = new Area(x - half, y - LABEL_HALF_HEIGHT, x + half, y + LABEL_HALF_HEIGHT);
            boolean betweenBoxes = area.left >= curve.x1 - ARROW && area.right <= curve.x2 + ARROW;
            if ((betweenBoxes || !options.selection().isEmpty())
                    && taken.stream().noneMatch(area::overlaps)) {
                taken.add(area);
                return new Label(way.connection, round(x), round(y));
            }
        }
        return null;
    }

    /** Room for "1,234/min" or "11.4% err", whichever is longer. */
    private static int labelWidth(ServiceConnection connection) {
        int rate = format("%,.0f/min", connection.perMinute()).length();
        return Math.max(rate, 8) * LABEL_CHAR_WIDTH + LABEL_PADDING;
    }

    private static int round(double value) {
        return (int) Math.round(value);
    }

    private static String format(String pattern, Object... values) {
        return String.format(Locale.ROOT, pattern, values);
    }

    /** Widths of a box and the space next to it, largest first. */
    private enum Size {
        LARGE(176, 84),
        MEDIUM(156, 66),
        SMALL(136, 50),
        SMALLEST(116, 38);

        private final int boxWidth;
        private final int gap;

        Size(int boxWidth, int gap) {
            this.boxWidth = boxWidth;
            this.gap = gap;
        }
    }

    /** A connection with the stops it passes, from left to right. */
    private static final class Way {

        private final ServiceConnection connection;
        private final boolean back;
        private final List<Stop> stops = new ArrayList<>();

        private Way(ServiceConnection connection, boolean back) {
            this.connection = connection;
            this.back = back;
        }

        private String from() {
            return back ? connection.called() : connection.caller();
        }

        private String to() {
            return back ? connection.caller() : connection.called();
        }
    }

    /** A box, or the lane of a line that passes a column. */
    private static final class Stop {

        private final String key;
        private final int level;
        private final boolean lane;
        private final List<Stop> left = new ArrayList<>();
        private final List<Stop> right = new ArrayList<>();
        private int index;
        private double wanted;
        private double y;

        private Stop(String key, int level, boolean lane) {
            this.key = key;
            this.level = level;
            this.lane = lane;
        }

        private int height() {
            return lane ? LANE_HEIGHT : BOX_HEIGHT;
        }

        private double top() {
            return y - height() / 2.0;
        }

        private List<Stop> neighbours() {
            List<Stop> all = new ArrayList<>(left);
            all.addAll(right);
            return all;
        }

        private double distanceTo(Stop below) {
            return (height() + below.height()) / 2.0 + (lane && below.lane ? LANE_SPACE : BOX_SPACE);
        }
    }

    private record Link(Stop from, Stop to) {

        private boolean crosses(Link other) {
            return from.level == other.from.level
                    && (long) (from.index - other.from.index) * (to.index - other.to.index) < 0;
        }
    }

    /** A curve that leaves and arrives horizontally. */
    private record Curve(double x1, double y1, double x2, double y2) {

        private String toPath() {
            double middle = (x1 + x2) / 2;
            return format("%.1f %.1fC%.1f %.1f %.1f %.1f %.1f %.1f", x1, y1, middle, y1, middle, y2, x2, y2);
        }

        private double xAt(double t) {
            double u = 1 - t;
            double middle = (x1 + x2) / 2;
            return u * u * u * x1 + 3 * u * t * middle + t * t * t * x2;
        }

        private double yAt(double t) {
            double u = 1 - t;
            return (u * u * u + 3 * u * u * t) * y1 + (3 * u * t * t + t * t * t) * y2;
        }
    }

    private record Area(double left, double top, double right, double bottom) {

        private boolean overlaps(Area other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }
    }
}

package in.codefarm.optic.query;

import in.codefarm.optic.model.SpanKind;
import in.codefarm.optic.model.SpanRecord;
import in.codefarm.optic.store.spi.TraceDetail;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Corrects the times of services whose clock differs from their caller's (LLD §20.7). A request can't be handled
 * outside the call that made it, so if it seems to be, the whole service is moved into the middle of that call. Only
 * for display; stored spans keep their times.
 */
final class ClockAlignment {

    private final SpanTree tree;
    private final List<SpanRecord> aligned = new ArrayList<>();

    private ClockAlignment(SpanTree tree) {
        this.tree = tree;
    }

    static TraceDetail align(TraceDetail detail) {
        boolean oneMachine = detail.spans().stream()
                        .map(span -> span.instance().host())
                        .distinct()
                        .count()
                < 2;
        if (oneMachine) {
            return detail;
        }
        var alignment = new ClockAlignment(SpanTree.of(detail.spans()));
        alignment.tree.roots().forEach(root -> alignment.place(root, root.start()));
        alignment.aligned.sort(SpanTree.BY_START);
        return new TraceDetail(detail.summary(), alignment.aligned);
    }

    private void place(SpanRecord span, Instant start) {
        SpanRecord placed = span.startingAt(start);
        aligned.add(placed);
        Duration shift = Duration.between(span.start(), start);
        for (SpanRecord child : tree.childrenOf(span)) {
            place(child, startOf(child, span, placed, shift));
        }
    }

    private static Instant startOf(SpanRecord child, SpanRecord parent, SpanRecord placedParent, Duration shift) {
        if (child.instance().host().equals(parent.instance().host())) {
            return child.start().plus(shift);
        }
        // Another machine: its own clock, whatever was wrong with the caller's.
        boolean handlesCall = parent.kind() == SpanKind.CLIENT && child.kind() == SpanKind.SERVER;
        return handlesCall && !fits(child, placedParent) ? middle(child, placedParent) : child.start();
    }

    /** The service may outlast a call that its caller gave up. */
    private static boolean fits(SpanRecord request, SpanRecord call) {
        return !request.start().isBefore(call.start())
                && !request.start().isAfter(call.end())
                && (!request.end().isAfter(call.end()) || request.duration().compareTo(call.duration()) > 0);
    }

    private static Instant middle(SpanRecord request, SpanRecord call) {
        Duration spare = call.duration().minus(request.duration());
        return spare.isNegative() ? call.start() : call.start().plus(spare.dividedBy(2));
    }
}

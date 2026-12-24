package in.codefarm.optic.query;

import in.codefarm.optic.model.SpanRecord;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spans of one trace by parent, siblings in start order. A span whose parent is not stored is a root; the one that has
 * no parent at all comes first, because start times of different services may not compare.
 */
record SpanTree(List<SpanRecord> roots, Map<String, List<SpanRecord>> children) {

    static final Comparator<SpanRecord> BY_START = Comparator.comparing(SpanRecord::start);

    static SpanTree of(List<SpanRecord> spans) {
        Set<String> ids = new HashSet<>();
        spans.forEach(span -> ids.add(span.spanId()));
        Map<String, List<SpanRecord>> children = new HashMap<>();
        List<SpanRecord> roots = new ArrayList<>();
        for (SpanRecord span : spans) {
            if (span.parentSpanId() == null || !ids.contains(span.parentSpanId())) {
                roots.add(span);
            } else {
                children.computeIfAbsent(span.parentSpanId(), id -> new ArrayList<>())
                        .add(span);
            }
        }
        roots.sort(Comparator.comparing((SpanRecord root) -> root.parentSpanId() != null)
                .thenComparing(BY_START));
        children.values().forEach(siblings -> siblings.sort(BY_START));
        return new SpanTree(roots, children);
    }

    List<SpanRecord> childrenOf(SpanRecord span) {
        return children.getOrDefault(span.spanId(), List.of());
    }
}

package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.SpanRecord;

public record SpanSignal(SpanRecord span) implements Signal {}

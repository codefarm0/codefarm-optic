package in.codefarm.optic.collect.buffer;

import in.codefarm.optic.model.LogRecord;

public record LogSignal(LogRecord record) implements Signal {}

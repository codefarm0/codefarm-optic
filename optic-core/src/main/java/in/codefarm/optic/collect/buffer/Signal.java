package in.codefarm.optic.collect.buffer;

/** A raw item produced by a collector before it is flushed (LLD §8.1). */
public sealed interface Signal permits HttpSignal, SpanSignal, LogSignal {}

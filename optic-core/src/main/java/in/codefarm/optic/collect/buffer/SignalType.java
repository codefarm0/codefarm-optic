package in.codefarm.optic.collect.buffer;

import java.util.Locale;

public enum SignalType {
    HTTP,
    SPAN,
    LOG;

    public String tagValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}

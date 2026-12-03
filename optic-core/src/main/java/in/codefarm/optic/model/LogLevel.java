package in.codefarm.optic.model;

public enum LogLevel {
    TRACE,
    DEBUG,
    INFO,
    WARN,
    ERROR;

    public boolean isAtLeast(LogLevel other) {
        return compareTo(other) >= 0;
    }
}

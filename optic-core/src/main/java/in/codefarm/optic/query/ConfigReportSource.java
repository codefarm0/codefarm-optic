package in.codefarm.optic.query;

/** Supplies the {@link ConfigReport}; implemented by the auto-configuration, which knows what was detected. */
@FunctionalInterface
public interface ConfigReportSource {

    /**
     * Builds the current report.
     *
     * @return effective configuration and features
     */
    ConfigReport report();
}

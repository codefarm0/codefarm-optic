package in.codefarm.optic.ui.view;

/**
 * Static UI settings.
 *
 * @param path base path of the UI, e.g. {@code /optic}
 * @param application application name shown in the header
 * @param assetVersion appended to asset URLs so browsers fetch new assets after an upgrade or restart
 */
public record UiSettings(String path, String application, String assetVersion) {}

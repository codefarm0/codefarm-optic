package in.codefarm.optic.query;

/**
 * One effective Optic setting.
 *
 * @param key property name
 * @param value effective value
 */
public record ConfigEntry(String key, String value) {}

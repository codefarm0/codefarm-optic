package in.codefarm.optic.query;

/**
 * Share of a business metric carrying one tag value.
 *
 * @param key tag key
 * @param value tag value
 * @param share fraction in {@code [0, 1]}
 */
public record TagShare(String key, String value, double share) {}

package in.codefarm.optic.query;

import in.codefarm.optic.model.Outcome;

/**
 * Number of requests with one outcome.
 *
 * @param outcome success, client error or server error
 * @param count requests
 * @param share fraction of all requests in {@code [0, 1]}
 */
public record OutcomeCount(Outcome outcome, long count, double share) {}

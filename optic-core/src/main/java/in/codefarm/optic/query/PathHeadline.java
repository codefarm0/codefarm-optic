package in.codefarm.optic.query;

import org.jspecify.annotations.Nullable;

/**
 * The most important thing about a request; the UI turns it into one sentence.
 *
 * @param kind which sentence applies
 * @param step the step it is about
 * @param caller the step that called it, if any
 */
public record PathHeadline(
        Kind kind, PathStep step, @Nullable PathStep caller) {

    /** The first kind that applies wins, in this order (LLD §19.7). */
    public enum Kind {
        /** The request failed because a network call did. */
        FAILED_CALL,
        /** The request failed inside the application. */
        FAILED,
        /** A step failed and the framework turned the error into a response, such as a 404. */
        ANSWERED,
        /** A step failed and its caller carried on. */
        HANDLED,
        /** One step ran several times and took the most time. */
        REPEATED,
        /** Most of the time went waiting for another service. */
        WAITED,
        /** One step took the most time. */
        SLOWEST
    }
}

package in.codefarm.optic.query;

import org.jspecify.annotations.Nullable;

/**
 * Why a step failed and what happened to the error.
 *
 * @param type exception simple class name, if any
 * @param message exception message, if any
 * @param origin whether the error started here, because no step below failed
 * @param handled whether the caller carried on without failing
 */
public record StepFailure(@Nullable String type, @Nullable String message, boolean origin, boolean handled) {

    /** The error came from a step below and went on to the caller. */
    public boolean passedOn() {
        return !origin && !handled;
    }

    /** The exception type without its usual suffix, or a plain word when there was no exception. */
    public String shortType() {
        if (type == null) {
            return "Error";
        }
        String shortened = type.replaceFirst("Exception$", "");
        return shortened.isEmpty() ? type : shortened;
    }
}

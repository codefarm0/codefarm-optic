package in.codefarm.optic.model;

public enum Outcome {
    SUCCESS,
    CLIENT_ERROR,
    SERVER_ERROR;

    public static Outcome ofStatus(int status) {
        if (status >= 500) {
            return SERVER_ERROR;
        }
        return status >= 400 ? CLIENT_ERROR : SUCCESS;
    }
}

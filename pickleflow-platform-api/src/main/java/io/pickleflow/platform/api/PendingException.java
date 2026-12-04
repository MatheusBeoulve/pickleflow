package io.pickleflow.platform.api;

/**
 * Thrown by a step, or anything it calls, that is not implemented yet: the node ends {@link Status#PENDING} instead of
 * {@link Status#FAILED}, and the rest of its scenario is skipped.
 */
public class PendingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a default message.
     */
    public PendingException() {
        super("not implemented yet");
    }

    /**
     * @param message what is missing
     */
    public PendingException(String message) {
        super(message);
    }
}

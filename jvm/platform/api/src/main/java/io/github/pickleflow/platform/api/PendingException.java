package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.io.Serial;

/**
 * Thrown by a step, or anything it calls, that is not implemented yet: the node ends {@link Status#PENDING} instead of
 * {@link Status#FAILED}, and under {@link OnChildFailure#STOP} the remaining steps of its scenario are skipped and the
 * scenario ends {@link Status#PENDING}.
 *
 * @since 0.1.0
 */
public class PendingException extends RuntimeException {

    @Serial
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

    /**
     * @param message what is missing
     * @param cause   why, such as the pending step this one reports
     */
    public PendingException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}

package io.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

/**
 * Thrown inside a step or middleware to mark the execution as {@link Status#PENDING} rather than failed.
 */
public class PendingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates a pending exception with a default message.
     */
    public PendingException() {
        super("TODO: implement step");
    }

    /**
     * Creates a pending exception with the supplied detail {@code message}.
     *
     * @param message detail message
     */
    public PendingException(String message) {
        super(message);
    }

    /**
     * Creates a pending exception with the supplied detail {@code message} and {@code cause}.
     *
     * @param message detail message
     * @param cause   underlying cause, or {@code null}
     */
    public PendingException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}

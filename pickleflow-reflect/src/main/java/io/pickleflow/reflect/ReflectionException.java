package io.pickleflow.reflect;

/**
 * Thrown when a reflective operation fails: a type cannot be instantiated, or a constructor, method or field cannot
 * be used. The cause, when there is one, is the failure the operation hit.
 *
 * @since 1.0.0
 */
public class ReflectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what failed
     */
    public ReflectionException(String message) {
        super(message);
    }

    /**
     * @param message what failed
     * @param cause   the underlying failure
     */
    public ReflectionException(String message, Throwable cause) {
        super(message, cause);
    }
}

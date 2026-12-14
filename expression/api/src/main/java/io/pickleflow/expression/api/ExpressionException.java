package io.pickleflow.expression.api;

import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.Objects;

/**
 * Thrown when an expression is malformed, fails to evaluate, or violates restricted-evaluation constraints.
 */
public class ExpressionException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public ExpressionException(String message) {
        super(message);
    }

    /**
     * @param message what went wrong
     * @param cause   underlying failure
     */
    public ExpressionException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }

    /**
     * @return what went wrong
     */
    @Override
    public String getMessage() {
        return Objects.requireNonNullElse(super.getMessage(), "");
    }
}

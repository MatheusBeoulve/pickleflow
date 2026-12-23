package io.github.pickleflow.gherkin.model;

import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.Objects;

/**
 * Base unchecked exception for Gherkin model and tag schema/binding errors.
 *
 * @since 0.1.0
 */
public class GherkinException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public GherkinException(String message) {
        super(message);
    }

    /**
     * @param message what went wrong
     * @param cause   the underlying failure
     */
    public GherkinException(String message, @Nullable Throwable cause) {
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

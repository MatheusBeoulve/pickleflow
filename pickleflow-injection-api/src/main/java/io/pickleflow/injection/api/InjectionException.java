package io.pickleflow.injection.api;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Thrown when dependency registration, instantiation, lookup, or scope disposal fails.
 */
public class InjectionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message what went wrong
     */
    public InjectionException(String message) {
        super(message);
    }

    /**
     * @param message what went wrong
     * @param cause   underlying failure
     */
    public InjectionException(String message, @Nullable Throwable cause) {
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

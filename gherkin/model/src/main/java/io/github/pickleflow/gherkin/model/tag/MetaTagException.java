package io.github.pickleflow.gherkin.model.tag;

import io.github.pickleflow.gherkin.model.GherkinException;

import java.io.Serial;

/**
 * Thrown when a {@link io.github.pickleflow.gherkin.model.Tag} cannot be bound to its {@code @Meta} annotation: a required
 * attribute is missing, or a value cannot be converted to its attribute's type.
 *
 * @since 0.1.0
 */
public class MetaTagException extends GherkinException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message why the tag cannot be bound
     */
    public MetaTagException(String message) {
        super(message);
    }

    /**
     * @param message why the tag cannot be bound
     * @param cause   the underlying failure
     */
    public MetaTagException(String message, Throwable cause) {
        super(message, cause);
    }
}

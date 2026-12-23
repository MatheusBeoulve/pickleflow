package io.github.pickleflow.gherkin.model;

/**
 * An element of a feature that knows where it was read from.
 *
 * @since 0.1.0
 */
public interface Located {

    /**
     * @return the 1-based line of the element's first character
     */
    int line();

    /**
     * @return the 1-based column of the element's first character, or {@code 0} if unknown
     */
    int column();

    /**
     * @return the element's {@link Location}
     */
    default Location location() {
        return new Location(Math.max(line(), 0), Math.max(column(), 0));
    }
}

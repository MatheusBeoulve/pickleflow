package io.github.pickleflow.glue.model.api;

/**
 * What a default converter converts.
 *
 * @since 0.1.0
 */
public enum DefaultKind {
    /** Anything no other converter converts. */
    ANY,
    /**
     * Step captures only, and of those only the anonymous ones, as Cucumber's default parameter transformer: the
     * anonymous parameter type's, such as {@code {}}, and a regular expression's groups; a named parameter type's
     * capture, such as {@code {word}}'s, it leaves to the converter of {@link #ANY}.
     */
    PARAMETER,
    /** Table rows, as entries. */
    TABLE_ENTRY,
    /** Table cells. */
    TABLE_CELL
}

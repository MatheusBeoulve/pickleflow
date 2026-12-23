package io.github.pickleflow.glue.model.api;

/**
 * What a default converter converts.
 *
 * @since 0.1.0
 */
public enum DefaultKind {
    /** Anything no other converter converts. */
    ANY,
    /** Step captures only. */
    PARAMETER,
    /** Table rows, as entries. */
    TABLE_ENTRY,
    /** Table cells. */
    TABLE_CELL
}

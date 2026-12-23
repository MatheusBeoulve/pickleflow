package io.github.pickleflow.glue.model.api;

/**
 * What a converter converts.
 *
 * @since 0.1.0
 */
public enum ConverterKind {
    /** A step capture, by placeholder. */
    PARAMETER_TYPE,
    /** A table. */
    DATA_TABLE_TYPE,
    /** A DocString, by content type. */
    DOC_STRING_TYPE,
    /** Whatever no other converter converts. */
    DEFAULT
}

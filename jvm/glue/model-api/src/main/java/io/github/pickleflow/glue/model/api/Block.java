package io.github.pickleflow.glue.model.api;

/**
 * What a step method takes after its captures.
 *
 * @since 0.1.0
 */
public enum Block {
    /** Nothing. */
    NONE,
    /** A table. */
    DATA_TABLE,
    /** A DocString. */
    DOC_STRING,
    /** A table or a DocString, whichever the step has. */
    ANY
}

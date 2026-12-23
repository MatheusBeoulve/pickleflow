package io.github.pickleflow.glue.model.api;

/**
 * What a class is.
 *
 * @since 0.1.0
 */
public enum ClassKind {
    /** A class, abstract or not. */
    CLASS,
    /** An interface that is no annotation type. */
    INTERFACE,
    /** An annotation type. */
    ANNOTATION,
    /** An enum. */
    ENUM,
    /** A record. */
    RECORD
}

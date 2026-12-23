package io.github.pickleflow.glue.model.api;

/**
 * An annotation attribute value a host cannot evaluate, such as a constant still being typed. Glue whose reading needs
 * such a value is left out without a problem: the code does not compile yet, and its compiler says why.
 *
 * @since 0.1.0
 */
public enum Unresolved {
    /** The one unresolved value. */
    VALUE
}

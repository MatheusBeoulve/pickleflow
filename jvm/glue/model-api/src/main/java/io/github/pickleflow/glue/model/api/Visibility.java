package io.github.pickleflow.glue.model.api;

/**
 * Which features glue applies to, as {@code @Glue} says.
 *
 * @since 0.1.0
 */
public enum Visibility {
    /** The features of its own package, in its own build module; not those of subpackages. */
    PACKAGE,
    /** The features of its own build module. */
    PROJECT,
    /** The features of its own build module and of every build module depending on it. */
    LIBRARY
}

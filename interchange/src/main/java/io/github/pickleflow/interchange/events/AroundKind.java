package io.github.pickleflow.interchange.events;

/**
 * What declared an around, which reports show it as.
 *
 * @since 0.1.0
 */
public enum AroundKind {
    /** Code wrapping a node, such as a hook or middleware. */
    AROUND,
    /** A configurer, setting up the node's scope before it runs, such as one a tag brings. */
    CONFIGURER
}

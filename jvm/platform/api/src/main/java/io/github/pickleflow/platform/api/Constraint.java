package io.github.pickleflow.platform.api;

/**
 * What must be held before a node starts, and stays held across its attempts; {@link Node} says how constraints are
 * taken, together with the descendants' of the node taking them.
 *
 * @since 0.1.0
 */
public sealed interface Constraint permits Lock, Permit {
}

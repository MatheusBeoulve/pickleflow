package io.pickleflow.platform.api;

/**
 * What must be held before a node starts, and stays held across its attempts; {@link Node} says how constraints are
 * taken, and what an ancestor holding one means for its subtree.
 *
 * @since 0.1.0
 */
public sealed interface Constraint permits Lock, Permit {
}

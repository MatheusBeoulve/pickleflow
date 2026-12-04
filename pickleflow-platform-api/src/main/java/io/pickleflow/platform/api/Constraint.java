package io.pickleflow.platform.api;

/** What must be held before a node starts, and stays held across its attempts. */
public sealed interface Constraint permits Lock, Permit {
}

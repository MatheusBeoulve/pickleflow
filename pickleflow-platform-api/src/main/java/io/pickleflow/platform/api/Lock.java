package io.pickleflow.platform.api;

import java.util.Objects;

/**
 * A lock on a named resource: nodes reading it run side by side, a node writing it runs alone. The lock covers the
 * holder's whole subtree: its descendants run under it, and those declaring a lock on the same resource are not kept
 * apart from each other, except that a {@link Access#WRITE WRITE} lock under a {@link Access#READ READ} one fails
 * (see {@link Node}).
 *
 * @param resource the resource's name, non-blank
 * @param access   whether the node reads or writes it
 * @since 0.1.0
 */
public record Lock(String resource, Access access) implements Constraint {

    /**
     * How a node uses the resource.
     *
     * @since 0.1.0
     */
    public enum Access {
        /** Shared with other readers. */
        READ,
        /** Exclusive. */
        WRITE
    }

    /**
     * Validates the lock.
     *
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code resource} is blank
     */
    public Lock {
        Objects.requireNonNull(resource, "resource");
        if (resource.isBlank()) {
            throw new IllegalArgumentException("a lock needs a resource");
        }
        Objects.requireNonNull(access, "access");
    }
}

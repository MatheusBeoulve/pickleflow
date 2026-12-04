package io.pickleflow.platform.api;

import java.util.Objects;

/**
 * A lock on a named resource: nodes reading it run side by side, a node writing it runs alone.
 *
 * @param resource the resource's name, non-blank
 * @param access   whether the node reads or writes it
 */
public record Lock(String resource, Access access) implements Constraint {

    /** How a node uses the resource. */
    public enum Access {
        /** Shared with other readers. */
        READ,
        /** Exclusive. */
        WRITE
    }

    /**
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

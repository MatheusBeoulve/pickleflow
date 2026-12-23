package io.github.pickleflow.platform.api;

import java.util.Objects;

/**
 * One of the permits of a named pool: at most {@code size} nodes holding one of the pool's permits run at once, wherever
 * they are in the tree, such as the scenarios sharing a pool of browsers. The node taking it takes its descendants'
 * constraints with it, and they run one after another (see {@link Node}).
 *
 * @param pool the pool's name, non-blank
 * @param size how many permits the pool has, positive; every permit of one pool must declare the same size
 * @since 0.1.0
 */
public record Permit(String pool, int size) implements Constraint {

    /**
     * Validates the permit.
     *
     * @throws NullPointerException     if {@code pool} is {@code null}
     * @throws IllegalArgumentException if {@code pool} is blank or {@code size} is not positive
     */
    public Permit {
        Objects.requireNonNull(pool, "pool");
        if (pool.isBlank()) {
            throw new IllegalArgumentException("a permit needs a pool");
        }
        if (size <= 0) {
            throw new IllegalArgumentException("pool '" + pool + "' needs a positive size");
        }
    }
}

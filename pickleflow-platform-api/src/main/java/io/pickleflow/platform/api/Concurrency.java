package io.pickleflow.platform.api;

import java.util.Objects;

/**
 * How a container's children run.
 *
 * @param mode        one after another, or side by side
 * @param maxParallel the most children running at once when {@link Mode#PARALLEL}; {@code 0} or less leaves it to the
 *                    runtime
 */
public record Concurrency(Mode mode, int maxParallel) {

    /** Whether children run one after another or side by side. */
    public enum Mode {
        /** One after another, in declaration order. */
        SERIAL,
        /** Side by side, up to {@link Concurrency#maxParallel()} at once. */
        PARALLEL
    }

    /**
     * @throws NullPointerException if {@code mode} is {@code null}
     */
    public Concurrency {
        Objects.requireNonNull(mode, "mode");
    }
}

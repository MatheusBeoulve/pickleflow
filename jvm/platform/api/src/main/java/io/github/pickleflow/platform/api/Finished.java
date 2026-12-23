package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node finished.
 *
 * @param node      the node
 * @param attempt   which attempt, from {@code 1}
 * @param result    how it ended
 * @param timestamp when the attempt finished
 * @since 0.1.0
 */
public record Finished(Node node, int attempt, Result result, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code result}, or {@code timestamp} is {@code null}
     * @throws IllegalArgumentException if {@code attempt} is less than {@code 1}
     */
    public Finished {
        Objects.requireNonNull(node, "node");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

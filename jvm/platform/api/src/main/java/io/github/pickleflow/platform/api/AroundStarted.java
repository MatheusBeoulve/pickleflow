package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * One of a node's {@link Node#arounds() arounds} started, in an attempt of the node.
 *
 * @param node      the node the around wraps
 * @param attempt   the node's attempt, from {@code 1}
 * @param around    the around
 * @param timestamp when the around started
 * @since 0.1.0
 */
public record AroundStarted(Node node, int attempt, Around around, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code around}, or {@code timestamp} is {@code null}
     * @throws IllegalArgumentException if {@code attempt} is less than {@code 1}
     */
    public AroundStarted {
        Objects.requireNonNull(node, "node");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(around, "around");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

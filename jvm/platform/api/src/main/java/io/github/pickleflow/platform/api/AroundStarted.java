package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * One of a node's {@link Node#arounds() arounds} started, in an attempt of the node.
 *
 * @param node      the node the around wraps
 * @param around    the around
 * @param timestamp when the around started
 * @since 0.1.0
 */
public record AroundStarted(Node node, Around around, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException if {@code node}, {@code around}, or {@code timestamp} is {@code null}
     */
    public AroundStarted {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(around, "around");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

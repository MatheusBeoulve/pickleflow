package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * One of a node's {@link Node#arounds() arounds} started, in an attempt of the node.
 *
 * @param node      the node the around wraps
 * @param around    the around
 * @param index     its 0-based position in {@code node.arounds()}, or {@code -1} when not known
 * @param timestamp when the around started
 * @since 0.1.0
 */
public record AroundStarted(Node node, Around around, int index, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code around}, or {@code timestamp} is {@code null}
     * @throws IllegalArgumentException if {@code index} is less than {@code -1}
     */
    public AroundStarted {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(around, "around");
        if (index < -1) {
            throw new IllegalArgumentException("around index cannot be less than -1: " + index);
        }
        Objects.requireNonNull(timestamp, "timestamp");
    }

    /**
     * An around's starting without its position in {@code node.arounds()}.
     *
     * @param node      see the component
     * @param around    see the component
     * @param timestamp see the component
     */
    public AroundStarted(Node node, Around around, Instant timestamp) {
        this(node, around, -1, timestamp);
    }
}

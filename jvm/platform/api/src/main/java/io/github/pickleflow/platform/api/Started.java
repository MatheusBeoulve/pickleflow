package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node started, its constraints held.
 *
 * @param node      the node
 * @param attempt   which attempt, from {@code 1}
 * @param timestamp when the attempt started
 * @since 0.1.0
 */
public record Started(Node node, int attempt, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node} or {@code timestamp} is {@code null}
     * @throws IllegalArgumentException if {@code attempt} is less than {@code 1}
     */
    public Started {
        Objects.requireNonNull(node, "node");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

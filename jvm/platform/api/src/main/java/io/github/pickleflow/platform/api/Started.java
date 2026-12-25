package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node started, its constraints held.
 *
 * @param node      the node
 * @param timestamp when the attempt started
 * @since 0.1.0
 */
public record Started(Node node, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException if {@code node} or {@code timestamp} is {@code null}
     */
    public Started {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

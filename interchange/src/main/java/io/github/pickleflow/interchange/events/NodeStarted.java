package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node started.
 *
 * @param node    the node's id
 * @param attempt which attempt, from 1
 * @param at      when
 * @since 0.1.0
 */
public record NodeStarted(String node, int attempt, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank or a count is out of range
     */
    public NodeStarted {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(at, "at");
    }
}

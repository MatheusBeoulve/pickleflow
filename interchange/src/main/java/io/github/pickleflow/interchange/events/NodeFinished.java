package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node finished.
 *
 * @param node    the node's id
 * @param attempt which attempt, from 1
 * @param outcome how it ended
 * @param at      when
 * @since 0.1.0
 */
public record NodeFinished(String node, int attempt, Outcome outcome, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank or a count is out of range
     */
    public NodeFinished {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }
}

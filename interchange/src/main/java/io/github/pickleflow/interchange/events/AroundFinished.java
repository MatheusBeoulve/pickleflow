package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An around finished wrapping an attempt of a node.
 *
 * @param node    the id of the node it wraps
 * @param attempt which attempt of the node, from 1
 * @param around  its name
 * @param outcome how it ended
 * @param at      when
 * @since 0.1.0
 */
public record AroundFinished(String node, int attempt, String around, Outcome outcome, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank or a count is out of range
     */
    public AroundFinished {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(around, "around");
        if (around.isBlank()) {
            throw new IllegalArgumentException("around cannot be blank");
        }
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }
}

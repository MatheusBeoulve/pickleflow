package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * A node will not run again: how it ended, over all its attempts.
 *
 * @param node     the node's id
 * @param outcome  how it ended
 * @param at       when
 * @since 0.1.0
 */
public record NodeCompleted(String node, Outcome outcome, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank
     */
    public NodeCompleted {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }
}

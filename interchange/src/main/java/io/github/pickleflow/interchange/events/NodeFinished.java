package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node finished.
 *
 * @param node    the node's id
 * @param outcome how it ended
 * @param at      when
 * @since 0.1.0
 */
public record NodeFinished(String node, Outcome outcome, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank
     */
    public NodeFinished {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }
}

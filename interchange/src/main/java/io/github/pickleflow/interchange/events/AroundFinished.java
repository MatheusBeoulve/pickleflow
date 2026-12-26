package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An around finished wrapping an attempt of a node.
 *
 * @param node    the id of the node it wraps
 * @param around  its name
 * @param kind    what declared it
 * @param outcome how it ended
 * @param at      when
 * @since 0.1.0
 */
public record AroundFinished(String node, String around, AroundKind kind, Outcome outcome, Instant at)
        implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank
     */
    public AroundFinished {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        Objects.requireNonNull(around, "around");
        if (around.isBlank()) {
            throw new IllegalArgumentException("around cannot be blank");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }
}

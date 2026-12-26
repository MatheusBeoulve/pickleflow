package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An around started wrapping an attempt of a node.
 *
 * @param node    the id of the node it wraps
 * @param around  its name
 * @param kind    what declared it
 * @param at      when
 * @since 0.1.0
 */
public record AroundStarted(String node, String around, AroundKind kind, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank
     */
    public AroundStarted {
        Objects.requireNonNull(node, "node");
        if (node.isBlank()) {
            throw new IllegalArgumentException("node cannot be blank");
        }
        Objects.requireNonNull(around, "around");
        if (around.isBlank()) {
            throw new IllegalArgumentException("around cannot be blank");
        }
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(at, "at");
    }
}

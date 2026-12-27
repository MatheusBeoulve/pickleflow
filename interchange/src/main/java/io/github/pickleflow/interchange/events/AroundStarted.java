package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * An around started wrapping an attempt of a node.
 *
 * @param node   the id of the node it wraps
 * @param around its name
 * @param kind   what declared it
 * @param index  its 0-based position in the node's {@link PlanNode#arounds()}, or {@code -1} when not known
 * @param at     when
 * @since 0.1.0
 */
public record AroundStarted(String node, String around, AroundKind kind, int index, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank or {@code index} is less than {@code -1}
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
        if (index < -1) {
            throw new IllegalArgumentException("around index cannot be less than -1: " + index);
        }
        Objects.requireNonNull(at, "at");
    }

    /**
     * An around's starting without its position in the node's {@link PlanNode#arounds()}.
     *
     * @param node   see the component
     * @param around see the component
     * @param kind   see the component
     * @param at     see the component
     */
    public AroundStarted(String node, String around, AroundKind kind, Instant at) {
        this(node, around, kind, -1, at);
    }
}

package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * An around finished wrapping an attempt of a node.
 *
 * @param node    the id of the node it wraps
 * @param around  its name
 * @param kind    what declared it
 * @param index   its 0-based position in the node's {@link PlanNode#arounds()}, or {@code -1} when not known
 * @param outcome how it ended
 * @param at      when
 * @param wrapped how what it wrapped ended, when it proceeded; {@code null} when it did not, so a report can tell the
 *                around's own time and failure from those of what it wrapped
 * @since 0.1.0
 */
public record AroundFinished(String node, String around, AroundKind kind, int index, Outcome outcome, Instant at,
                             @Nullable Outcome wrapped) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if a text is blank or {@code index} is less than {@code -1}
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
        if (index < -1) {
            throw new IllegalArgumentException("around index cannot be less than -1: " + index);
        }
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(at, "at");
    }

    /**
     * An around's finishing that does not tell its position or what it wrapped.
     *
     * @param node    see the component
     * @param around  see the component
     * @param kind    see the component
     * @param outcome see the component
     * @param at      see the component
     */
    public AroundFinished(String node, String around, AroundKind kind, Outcome outcome, Instant at) {
        this(node, around, kind, -1, outcome, at, null);
    }
}

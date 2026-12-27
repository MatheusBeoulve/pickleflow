package io.github.pickleflow.platform.api;

import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.Objects;

/**
 * One of a node's {@link Node#arounds() arounds} returned or threw, in an attempt of the node.
 *
 * <p>Its result is the around's own: {@link Status#PASSED} when it returned, whether it proceeded or not, else
 * as the engine classifies what it threw (see {@link FailureClassifier}), with it: {@link Status#PENDING} for a
 * {@link PendingException}, else {@link Status#FAILED} unless a classifier tells otherwise. What it threw may be the
 * failure of what it wrapped passing through.</p>
 *
 * @param node      the node the around wraps
 * @param around    the around
 * @param index     its 0-based position in {@code node.arounds()}, or {@code -1} when not known
 * @param result    how the around ended, its duration including what it wrapped
 * @param timestamp when the around finished
 * @param wrapped   how what it wrapped ended, when it proceeded; {@code null} when it did not, so a report can tell
 *                  the around's own time and failure from those of what it wrapped
 * @since 0.1.0
 */
public record AroundFinished(Node node, Around around, int index, Result result, Instant timestamp,
                             @Nullable Result wrapped) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code around}, {@code result}, or {@code timestamp} is
     *                                  {@code null}
     * @throws IllegalArgumentException if {@code index} is less than {@code -1}
     */
    public AroundFinished {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(around, "around");
        if (index < -1) {
            throw new IllegalArgumentException("around index cannot be less than -1: " + index);
        }
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(timestamp, "timestamp");
    }

    /**
     * An around's finishing that does not tell its position or what it wrapped.
     *
     * @param node      see the component
     * @param around    see the component
     * @param result    see the component
     * @param timestamp see the component
     */
    public AroundFinished(Node node, Around around, Result result, Instant timestamp) {
        this(node, around, -1, result, timestamp, null);
    }
}

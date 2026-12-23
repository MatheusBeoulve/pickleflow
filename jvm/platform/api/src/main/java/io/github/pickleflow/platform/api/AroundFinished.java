package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * One of a node's {@link Node#arounds() arounds} returned or threw, in an attempt of the node.
 *
 * <p>Its result is the around's own: {@link Status#PASSED} when it returned, whether it proceeded or not, else
 * {@link Status#PENDING} for a {@link PendingException} or {@link Status#FAILED}, with what it threw, which may be
 * the failure of what it wrapped passing through.</p>
 *
 * @param node      the node the around wraps
 * @param attempt   the node's attempt, from {@code 1}
 * @param around    the around
 * @param result    how the around ended, its duration including what it wrapped
 * @param timestamp when the around finished
 * @since 0.1.0
 */
public record AroundFinished(Node node, int attempt, Around around, Result result, Instant timestamp)
        implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code around}, {@code result}, or {@code timestamp} is
     *                                  {@code null}
     * @throws IllegalArgumentException if {@code attempt} is less than {@code 1}
     */
    public AroundFinished {
        Objects.requireNonNull(node, "node");
        if (attempt < 1) {
            throw new IllegalArgumentException("attempt must be positive: " + attempt);
        }
        Objects.requireNonNull(around, "around");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

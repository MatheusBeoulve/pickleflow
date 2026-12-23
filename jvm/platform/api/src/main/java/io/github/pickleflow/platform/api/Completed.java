package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * A node ended, after its policies: published once per node, last of its events, including for nodes that never
 * started (a policy or an around did not proceed, a sibling stopped them, the run was interrupted). Its result is the
 * one reports use, since a policy can change the outcome of the last attempt, such as a timeout or a retry giving up.
 * "Once" is per run of the node: the steps of a scenario that runs again, as a retried one does, complete again.
 *
 * @param node      the node
 * @param attempts  how many attempts started, {@code 0} when none did
 * @param result    how the node ended
 * @param timestamp when the node completed
 * @since 0.1.0
 */
public record Completed(Node node, int attempts, Result result, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException     if {@code node}, {@code result}, or {@code timestamp} is {@code null}
     * @throws IllegalArgumentException if {@code attempts} is negative
     */
    public Completed {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(timestamp, "timestamp");
        if (attempts < 0) {
            throw new IllegalArgumentException("attempts cannot be negative: " + attempts);
        }
    }
}

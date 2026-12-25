package io.github.pickleflow.platform.api;

import java.time.Instant;
import java.util.Objects;

/**
 * An attempt of a node finished.
 *
 * @param node      the node
 * @param result    how it ended
 * @param timestamp when the attempt finished
 * @since 0.1.0
 */
public record Finished(Node node, Result result, Instant timestamp) implements Event {

    /**
     * Validates the event.
     *
     * @throws NullPointerException if {@code node}, {@code result}, or {@code timestamp} is {@code null}
     */
    public Finished {
        Objects.requireNonNull(node, "node");
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(timestamp, "timestamp");
    }
}

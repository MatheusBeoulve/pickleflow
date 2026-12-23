package io.github.pickleflow.interchange.events;

import java.time.Instant;
import java.util.Objects;

/**
 * The first event of a run: what will run, before any of it does.
 *
 * @param producer what ran it, such as {@code pickleflow-jvm}
 * @param root     the run's tree, a node of kind {@link Kind#RUN}
 * @param at       when the run started
 * @since 0.1.0
 */
public record Plan(String producer, PlanNode root, Instant at) implements RunEvent {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code producer} is blank or {@code root} is not the run
     */
    public Plan {
        Objects.requireNonNull(producer, "producer");
        if (producer.isBlank()) {
            throw new IllegalArgumentException("a plan needs its producer");
        }
        Objects.requireNonNull(root, "root");
        if (root.kind() != Kind.RUN) {
            throw new IllegalArgumentException("a plan's root is the run, not a " + root.kind());
        }
        Objects.requireNonNull(at, "at");
    }
}

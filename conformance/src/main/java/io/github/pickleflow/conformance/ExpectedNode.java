package io.github.pickleflow.conformance;

import io.github.pickleflow.interchange.events.Kind;
import io.github.pickleflow.interchange.events.Status;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * A node of a run, as a case expects it or a run made it.
 *
 * @param kind     what it is
 * @param name     its name, or {@code null} when it is not checked, as the run's, which each host names its own way
 * @param status   how it ended; a node that never completed is {@link Status#SKIPPED}
 * @param attempts how many times it ran, or {@code null} when it is not checked
 * @param failure  the message of its failure, or {@code null} when it is not checked
 * @param children what it holds, in order
 * @since 0.1.0
 */
public record ExpectedNode(Kind kind, @Nullable String name, Status status, @Nullable Integer attempts,
                           @Nullable String failure, List<ExpectedNode> children) {

    /**
     * @throws NullPointerException if {@code kind}, {@code status} or {@code children} is {@code null}
     */
    public ExpectedNode {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        children = List.copyOf(children);
    }
}

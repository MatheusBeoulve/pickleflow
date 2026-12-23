package io.github.pickleflow.platform.api;

import java.util.List;
import java.util.Objects;

/**
 * A node that does something: a step.
 *
 * @param descriptor  what the node is
 * @param policies    what wraps it from outside, outermost first
 * @param arounds     what wraps its action from inside its lifetime, outermost first
 * @param constraints what must be held before it starts
 * @param action      what it does
 * @since 0.1.0
 */
public record Leaf(Descriptor descriptor, List<Middleware> policies, List<Around> arounds,
                   List<Constraint> constraints, Action action) implements Node {

    /**
     * Validates and copies the leaf.
     *
     * @throws NullPointerException if a component or element is {@code null}
     */
    public Leaf {
        Objects.requireNonNull(descriptor, "descriptor");
        policies = List.copyOf(policies);
        arounds = List.copyOf(arounds);
        constraints = List.copyOf(constraints);
        Objects.requireNonNull(action, "action");
    }
}

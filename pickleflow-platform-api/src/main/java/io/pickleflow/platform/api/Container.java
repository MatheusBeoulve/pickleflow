package io.pickleflow.platform.api;

import java.util.List;
import java.util.Objects;

/**
 * A node with children: the run, a feature, a rule, an outline, its examples, a group or a scenario.
 *
 * @param descriptor     what the node is
 * @param concurrency    how its children run
 * @param onChildFailure what a failing child does to the rest and to this node
 * @param policies       what wraps it from outside, outermost first
 * @param arounds        what wraps its children from inside its lifetime, outermost first
 * @param constraints    what must be held before it starts
 * @param children       its children, in declaration order
 */
public record Container(Descriptor descriptor, Concurrency concurrency, OnChildFailure onChildFailure,
                        List<Middleware> policies, List<Middleware> arounds, List<Constraint> constraints,
                        List<Node> children) implements Node {

    /**
     * Validates and copies the container.
     *
     * @throws NullPointerException if a component or element is {@code null}
     */
    public Container {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(concurrency, "concurrency");
        Objects.requireNonNull(onChildFailure, "onChildFailure");
        policies = List.copyOf(policies);
        arounds = List.copyOf(arounds);
        constraints = List.copyOf(constraints);
        children = List.copyOf(children);
    }
}

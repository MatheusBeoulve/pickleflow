package io.github.pickleflow.platform.api;

import java.util.List;
import java.util.Objects;

/**
 * A node with children: the run, a feature, a rule, an outline, its examples, or a scenario.
 *
 * @param descriptor     what the node is
 * @param parallelism    how many children run at once: {@code 1} for one after another in declaration order,
 *                       {@code 0} for as many as the runtime decides, or at most that many; one after another, whatever
 *                       it says, in the subtree of a node holding a write lock or a permit (see {@link Node})
 * @param onChildFailure what a failing child does to the rest and to this node
 * @param policies       what wraps it from outside, outermost first
 * @param arounds        what wraps its children from inside its lifetime, outermost first
 * @param constraints    what must be held before it starts
 * @param children       its children, in declaration order
 * @since 0.1.0
 */
public record Container(Descriptor descriptor, int parallelism, OnChildFailure onChildFailure,
                        List<Middleware> policies, List<Around> arounds, List<Constraint> constraints,
                        List<Node> children) implements Node {

    /**
     * Validates and copies the container.
     *
     * @throws NullPointerException     if a component or element is {@code null}
     * @throws IllegalArgumentException if {@code parallelism} is negative
     */
    public Container {
        Objects.requireNonNull(descriptor, "descriptor");
        if (parallelism < 0) {
            throw new IllegalArgumentException(
                    "node '" + descriptor.id() + "' has a negative parallelism: " + parallelism);
        }
        Objects.requireNonNull(onChildFailure, "onChildFailure");
        policies = List.copyOf(policies);
        arounds = List.copyOf(arounds);
        constraints = List.copyOf(constraints);
        children = List.copyOf(children);
    }
}

package io.github.pickleflow.platform.api;

import java.util.Map;
import java.util.Objects;

/**
 * Middleware wrapping a node from outside, in its parent's lifetime, with the name reports show it by and what it
 * declares of itself.
 *
 * @param name       what the policy is called in reports, such as the tag {@code @Retry} that made it
 * @param attributes what it declares of itself, by name, in the order given (see {@link Attributed})
 * @param middleware what wraps
 * @since 0.1.0
 */
public record Policy(String name, Map<String, Value> attributes, Middleware middleware) {

    /**
     * The attribute by which a policy declares, {@code true}, that it may proceed more than once, running the node
     * again: a report then holds what fails in the node until it knows whether the node runs again.
     */
    public static final String RERUNS = "pickleflow.reruns";

    /**
     * Validates and copies the policy.
     *
     * @throws NullPointerException     if a component, a name or a value is {@code null}
     * @throws IllegalArgumentException if {@code name} or an attribute's name is blank
     */
    public Policy {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a policy needs a name");
        }
        attributes = Value.Fields.copy(attributes);
        Objects.requireNonNull(middleware, "middleware");
    }
}

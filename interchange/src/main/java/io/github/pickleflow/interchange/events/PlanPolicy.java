package io.github.pickleflow.interchange.events;

import java.util.Map;
import java.util.Objects;

/**
 * A policy wrapping a planned node from outside, as it declares itself before anything runs.
 *
 * <p>An attribute whose name starts with {@code pickleflow.} is one PickleFlow defines: {@value #RERUNS}, {@code true}
 * when the policy may run the node again, so a report holds what fails in the node until it knows whether it does.</p>
 *
 * @param name       what it is called, such as the tag {@code @Retry} that made it
 * @param attributes what it declares of itself, by name, in the order given
 * @since 0.1.0
 */
public record PlanPolicy(String name, Map<String, Value> attributes) {

    /** The attribute by which a policy declares it may run the node again. */
    public static final String RERUNS = "pickleflow.reruns";

    /**
     * @throws NullPointerException     if a component, a name or a value is {@code null}
     * @throws IllegalArgumentException if {@code name} or an attribute's name is blank
     */
    public PlanPolicy {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) {
            throw new IllegalArgumentException("a policy needs a name");
        }
        attributes = new Value.Fields(attributes).values();
    }

    /**
     * @return whether it declares it may run the node again
     */
    public boolean reruns() {
        return attributes.get(RERUNS) instanceof Value.Flag(boolean reruns) && reruns;
    }
}

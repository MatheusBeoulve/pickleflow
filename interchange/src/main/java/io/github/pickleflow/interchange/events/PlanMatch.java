package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * The definition a planned step runs, and what its captures took of the step's text.
 *
 * @param location  the definition, as its host names it, such as {@code com.acme.CartSteps.add(int)} on the JVM
 * @param arguments its captures, in its pattern's order
 * @since 0.1.0
 */
public record PlanMatch(String location, List<Argument> arguments) {

    /**
     * @throws NullPointerException if a component or an argument is {@code null}
     */
    public PlanMatch {
        Objects.requireNonNull(location, "location");
        arguments = List.copyOf(arguments);
    }

    /**
     * What a capture took of a step's text.
     *
     * @param value  the text it took, or {@code null} for an optional one that took nothing
     * @param offset where that text starts in the step's text, from 0; -1 for one that took nothing
     * @since 0.1.0
     */
    public record Argument(@Nullable String value, int offset) {

        /**
         * @throws IllegalArgumentException if {@code offset} is below -1
         */
        public Argument {
            if (offset < -1) {
                throw new IllegalArgumentException("an argument at offset " + offset);
            }
        }
    }
}

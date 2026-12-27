package io.github.pickleflow.interchange.events;

import java.util.Objects;

/**
 * A tag where the feature file writes it.
 *
 * @param name   its name, with its leading {@code @}
 * @param line   the line it is on, from 1; 0 when not known
 * @param column the column it starts on, from 1; 0 when not known
 * @since 0.1.0
 */
public record PlanTag(String name, int line, int column) {

    /**
     * @throws NullPointerException     if {@code name} is {@code null}
     * @throws IllegalArgumentException if a position is negative
     */
    public PlanTag {
        Objects.requireNonNull(name, "name");
        if (line < 0 || column < 0) {
            throw new IllegalArgumentException("tag '" + name + "' has a negative position");
        }
    }
}

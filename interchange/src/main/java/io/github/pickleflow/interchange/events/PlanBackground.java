package io.github.pickleflow.interchange.events;

import java.util.Objects;

/**
 * The header of a background whose steps a scenario runs first.
 *
 * @param keyword     its keyword as written, such as {@code Background}
 * @param name        its name; empty for none
 * @param description its description; empty for none
 * @param line        the line its keyword is on, from 1; 0 when not known
 * @since 0.1.0
 */
public record PlanBackground(String keyword, String name, String description, int line) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if {@code line} is negative
     */
    public PlanBackground {
        Objects.requireNonNull(keyword, "keyword");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        if (line < 0) {
            throw new IllegalArgumentException("a background on a negative line");
        }
    }
}

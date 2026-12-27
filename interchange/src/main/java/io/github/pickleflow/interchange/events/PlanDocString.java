package io.github.pickleflow.interchange.events;

import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * A step's DocString, as the feature file writes it.
 *
 * @param content   its text, between its delimiters
 * @param mediaType the content type written after its opening delimiter, or {@code null} for none
 * @param delimiter the delimiter it is written between, such as {@code """}
 * @param line      the line of its opening delimiter, from 1; 0 when not known
 * @since 0.1.0
 */
public record PlanDocString(String content, @Nullable String mediaType, String delimiter, int line) {

    /**
     * @throws NullPointerException     if a component but {@code mediaType} is {@code null}
     * @throws IllegalArgumentException if {@code line} is negative
     */
    public PlanDocString {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(delimiter, "delimiter");
        if (line < 0) {
            throw new IllegalArgumentException("a DocString on a negative line");
        }
    }
}

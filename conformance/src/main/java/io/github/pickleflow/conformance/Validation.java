package io.github.pickleflow.conformance;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What a validation case checks: the diagnostics a host must find in its feature file, read with a vocabulary.
 *
 * @param vocabulary  the vocabulary file, relative to the case's folder, in the interchange vocabulary format
 * @param strictTags  how strict tags are, or {@code null} when they are off
 * @param diagnostics the diagnostics expected, all of them, in the order of where they start
 * @since 0.1.0
 */
public record Validation(String vocabulary, @Nullable StrictTags strictTags, List<ExpectedDiagnostic> diagnostics) {

    /**
     * @throws NullPointerException if {@code vocabulary} or {@code diagnostics} is {@code null}
     */
    public Validation {
        Objects.requireNonNull(vocabulary, "vocabulary");
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * Strict tags: a tag or attribute no tag type declares is a diagnostic.
     *
     * @param severity   the severity of those diagnostics, {@code ERROR} or {@code WARNING}
     * @param allowFlags whether a tag with no tag type is still accepted when it has no value or attributes
     */
    public record StrictTags(String severity, boolean allowFlags) {

        /**
         * @throws NullPointerException     if {@code severity} is {@code null}
         * @throws IllegalArgumentException if it is neither {@code ERROR} nor {@code WARNING}
         */
        public StrictTags {
            if (!Objects.requireNonNull(severity, "severity").equals("ERROR") && !severity.equals("WARNING")) {
                throw new IllegalArgumentException("strict tags are ERROR or WARNING, not " + severity);
            }
        }
    }
}

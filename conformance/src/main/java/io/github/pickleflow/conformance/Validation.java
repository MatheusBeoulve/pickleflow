package io.github.pickleflow.conformance;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * What a validation case checks: the diagnostics a host must find in its feature files, read with a vocabulary.
 *
 * @param vocabulary  the vocabulary file, relative to the case's folder, in the interchange vocabulary format
 * @param noFile      whether its feature files are read as texts with no file, whose directory is not known, rather
 *                    than as the files at their paths
 * @param strictTags  how strict tags are, or {@code null} when they are off
 * @param vocabularyProblems the problems expected of reading the vocabulary, all of them; each entry with one is
 *                           left out of it
 * @param diagnostics the diagnostics expected, all of them, in the order of where they start
 * @since 0.1.0
 */
public record Validation(String vocabulary, boolean noFile, @Nullable StrictTags strictTags,
                         List<VocabularyProblem> vocabularyProblems, List<ExpectedDiagnostic> diagnostics) {

    /**
     * @throws NullPointerException if {@code vocabulary}, {@code vocabularyProblems} or {@code diagnostics} is
     *                              {@code null}
     */
    public Validation {
        Objects.requireNonNull(vocabulary, "vocabulary");
        vocabularyProblems = List.copyOf(vocabularyProblems);
        diagnostics = List.copyOf(diagnostics);
    }

    /**
     * A problem of reading a vocabulary, as the vocabulary format's readers report it.
     *
     * @param code what is wrong, such as {@code INVALID} or {@code DUPLICATE}
     * @param path where, such as {@code stepTypes[1].pattern}
     */
    public record VocabularyProblem(String code, String path) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public VocabularyProblem {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(path, "path");
        }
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

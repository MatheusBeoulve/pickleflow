package io.github.pickleflow.gherkin.model.vocabulary;

import java.util.Objects;

/**
 * Something wrong in vocabulary data, found by {@link Vocabularies#read(Object)}: the part it is in is left out, the
 * rest is read.
 *
 * @param code    what is wrong, a stable code tools act on
 * @param path    where, as a path into the data ({@code tagTypes[3].attributes[0].type})
 * @param message what is wrong, in English
 * @since 0.1.0
 */
public record VocabularyProblem(Code code, String path, String message) {

    /** What is wrong. */
    public enum Code {
        /** The data is not a vocabulary of a format this version reads; nothing is read. */
        UNSUPPORTED_FORMAT,
        /** A required field is missing. */
        MISSING,
        /** A field holds the wrong kind of value (text for a list, ...). */
        WRONG_TYPE,
        /** A field's value is not allowed (an unknown target, a default that does not fit its type, ...). */
        INVALID,
        /** Two entries clash, such as two tag types with one name; the later one is left out. */
        DUPLICATE,
        /** The data is nested deeper, or holds more entries or longer text, than vocabulary data may. */
        TOO_LARGE
    }

    /**
     * @throws NullPointerException if a component is {@code null}
     */
    public VocabularyProblem {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(message, "message");
    }
}

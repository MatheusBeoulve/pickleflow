package io.github.pickleflow.gherkin.model.docstring;

import org.jspecify.annotations.Nullable;

import java.net.URI;

/**
 * A problem in the content of a DocString of a specification, found by {@code DocStrings#validate}.
 *
 * @param source      the file of the DocString, or {@code null} if unknown
 * @param line        the 1-based line of the file the problem is on
 * @param contentType the DocString's content type, empty if it has none
 * @param message     a description of the problem
 * @since 0.1.0
 */
public record DocStringViolation(@Nullable URI source, int line, String contentType, String message) {

    @Override
    public String toString() {
        return (source != null ? source + ":" : "line ") + line + ": " + contentType + " DocString: " + message;
    }
}

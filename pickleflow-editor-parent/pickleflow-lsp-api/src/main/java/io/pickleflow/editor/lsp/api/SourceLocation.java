package io.pickleflow.editor.lsp.api;

import java.net.URI;
import java.util.Objects;

/**
 * A declaration site in a source file, for jumping from a feature file to a step definition or tag declaration.
 *
 * @param uri    the source file's URI
 * @param line   1-based line number
 * @param column 1-based column number
 * @since 0.1.0
 */
public record SourceLocation(URI uri, int line, int column) {

    /**
     * Validates location components.
     *
     * @throws NullPointerException     if {@code uri} is {@code null}
     * @throws IllegalArgumentException if {@code line} or {@code column} is less than {@code 1}
     */
    public SourceLocation {
        Objects.requireNonNull(uri, "uri");
        if (line < 1) {
            throw new IllegalArgumentException("line must be >= 1, got " + line);
        }
        if (column < 1) {
            throw new IllegalArgumentException("column must be >= 1, got " + column);
        }
    }

    /**
     * Creates a location at the start of {@code line} (column {@code 1}).
     *
     * @param uri  the source file's URI
     * @param line 1-based line number
     * @return the location
     */
    public static SourceLocation of(URI uri, int line) {
        return new SourceLocation(uri, line, 1);
    }
}

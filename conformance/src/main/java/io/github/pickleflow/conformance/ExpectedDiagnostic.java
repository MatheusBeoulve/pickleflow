package io.github.pickleflow.conformance;

import java.util.Map;
import java.util.Objects;

/**
 * A diagnostic, as a case expects it or a host found it.
 *
 * @param file      the feature file it is in, as the case's {@code features} name it
 * @param code      its code, {@code owner/NAME}, as interchange diagnostics give it
 * @param severity  {@code ERROR}, {@code WARNING} or {@code INFORMATION}
 * @param line      the line it starts on, from 1
 * @param column    the column it starts at, from 1, in UTF-16 code units
 * @param arguments the arguments its code documents: what a case gives is checked, the others not; texts, or lists of
 *                  texts
 * @since 0.1.0
 */
public record ExpectedDiagnostic(String file, String code, String severity, int line, int column, Map<String, Object> arguments) {

    /**
     * @throws NullPointerException     if a component is {@code null}
     * @throws IllegalArgumentException if the line or column is below 1
     */
    public ExpectedDiagnostic {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(severity, "severity");
        if (line < 1 || column < 1) {
            throw new IllegalArgumentException("a diagnostic is at line " + line + ", column " + column);
        }
        arguments = Map.copyOf(arguments);
    }
}

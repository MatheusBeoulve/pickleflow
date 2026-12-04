package io.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A problem found in a text, at a range of it: what it is ({@link Problem}), the arguments describing it, and the
 * ranges related to it, such as the first of two repeated attributes. Tools act on the problem and its arguments;
 * {@link #message()} words it in English.
 *
 * @param problem   what is wrong
 * @param arguments what describes it, as each {@link Problem} lists, in order
 * @param offset    the offset where it starts
 * @param end       the offset where it ends, after {@code offset} unless the text is empty
 * @param related   other ranges it concerns, as each {@link Problem} says
 * @param severity  how bad the problem is
 * @since 1.0.0
 */
public record Diagnostic(Problem problem, Map<String, String> arguments, int offset, int end, List<Range> related,
                         Severity severity) {

    /** How bad a problem is. */
    public enum Severity {
        /** The text is wrong. */
        ERROR,
        /** The text works, but should change, such as a deprecated tag. */
        WARNING
    }

    /**
     * A range of the text.
     *
     * @param offset where it starts
     * @param end    where it ends
     */
    public record Range(int offset, int end) {

        /**
         * @throws IllegalArgumentException if it is not a range
         */
        public Range {
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }
    }

    /**
     * @throws IllegalArgumentException if the range is not one
     */
    public Diagnostic {
        Objects.requireNonNull(problem, "problem");
        Objects.requireNonNull(arguments, "arguments");
        Objects.requireNonNull(severity, "severity");
        arguments = arguments.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        related = List.copyOf(related);
        if (offset < 0 || end < offset) {
            throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
        }
    }

    /**
     * Creates a diagnostic with its problem's default severity.
     *
     * @param problem   what is wrong
     * @param arguments what describes it
     * @param offset    where it starts
     * @param end       where it ends
     * @param related   other ranges it concerns
     */
    public Diagnostic(Problem problem, Map<String, String> arguments, int offset, int end, List<Range> related) {
        this(problem, arguments, offset, end, related, Objects.requireNonNull(problem, "problem").severity());
    }

    /**
     * @param problem what is wrong
     * @param offset  where it starts
     * @param end     where it ends
     * @param keysAndValues the arguments, a key then its value
     * @return the diagnostic, relating to nothing else
     */
    public static Diagnostic of(Problem problem, int offset, int end, String... keysAndValues) {
        return new Diagnostic(problem, argumentMap(keysAndValues), offset, end, List.of());
    }

    /**
     * @param keysAndValues keys and values, alternately
     * @return them as arguments, in order
     * @throws IllegalArgumentException if a key has no value
     */
    public static Map<String, String> argumentMap(String... keysAndValues) {
        if (keysAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("Arguments come as keys and values");
        }
        Map<String, String> arguments = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            arguments.put(keysAndValues[i], keysAndValues[i + 1]);
        }
        return arguments;
    }

    /**
     * @param more a range it concerns too
     * @return this diagnostic, relating to {@code more} as well
     */
    public Diagnostic relatedTo(Range more) {
        List<Range> all = new ArrayList<>(related);
        all.add(Objects.requireNonNull(more, "more"));
        return new Diagnostic(problem, arguments, offset, end, all, severity);
    }

    /**
     * Returns this diagnostic with the given severity.
     *
     * @param severity the severity to apply
     * @return a diagnostic with {@code severity}
     */
    public Diagnostic withSeverity(Severity severity) {
        Objects.requireNonNull(severity, "severity");
        return this.severity == severity ? this : new Diagnostic(problem, arguments, offset, end, related, severity);
    }

    /**
     * @return the problem in English
     */
    public String message() {
        return problem.message(arguments);
    }
}

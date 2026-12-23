package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A problem found in a text, at a range of it: what it is ({@link Problem}), the arguments describing it, and the
 * ranges related to it, such as the first of two repeated attributes. Tools act on the problem and its arguments;
 * {@link #message()} words it in English.
 *
 * <p>An argument is a text ({@link #arguments()}) or a list of texts ({@link #lists()}), as each {@link Problem}
 * lists; no name is both. A list is never packed into one text, so its items may hold any character.</p>
 *
 * @param problem   what is wrong
 * @param arguments the arguments that are texts, as each {@link Problem} lists, in order
 * @param offset    the offset where it starts
 * @param end       the offset where it ends, after {@code offset} unless the text is empty
 * @param related   other ranges it concerns, as each {@link Problem} says
 * @param severity  how bad the problem is
 * @param lists     the arguments that are lists of texts, as each {@link Problem} lists, in order
 * @since 0.1.0
 */
public record Diagnostic(Problem problem, Map<String, String> arguments, int offset, int end, List<Range> related,
                         Severity severity, Map<String, List<String>> lists) {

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
     * @throws IllegalArgumentException if the range is not one, or an argument is both a text and a list, or is
     *                                  not one its problem {@linkplain Problem#arguments() declares} as that
     */
    public Diagnostic {
        Objects.requireNonNull(problem, "problem");
        Objects.requireNonNull(arguments, "arguments");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(lists, "lists");
        arguments = arguments.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        Map<String, List<String>> copy = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> list : lists.entrySet()) {
            if (arguments.containsKey(list.getKey())) {
                throw new IllegalArgumentException("Argument '" + list.getKey() + "' is both a text and a list");
            }
            copy.put(list.getKey(), List.copyOf(list.getValue()));
        }
        lists = copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
        declared(problem, arguments.keySet(), false);
        declared(problem, lists.keySet(), true);
        related = List.copyOf(related);
        if (offset < 0 || end < offset) {
            throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
        }
    }

    /**
     * Creates a diagnostic whose arguments are all texts.
     *
     * @param problem   what is wrong
     * @param arguments what describes it
     * @param offset    where it starts
     * @param end       where it ends
     * @param related   other ranges it concerns
     * @param severity  how bad the problem is
     */
    public Diagnostic(Problem problem, Map<String, String> arguments, int offset, int end, List<Range> related,
                      Severity severity) {
        this(problem, arguments, offset, end, related, severity, Map.of());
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
        return new Diagnostic(problem, arguments, offset, end, all, severity, lists);
    }

    /** Checks the arguments against the problem's catalog, so that what tools read is what it documents. */
    private static void declared(Problem problem, Set<String> names, boolean list) {
        for (String name : names) {
            if (problem.arguments().stream().noneMatch(argument -> argument.name().equals(name)
                    && argument.list() == list)) {
                throw new IllegalArgumentException(problem + " declares no " + (list ? "list" : "text")
                        + " argument '" + name + "'");
            }
        }
    }

    /**
     * @param name  an argument's name
     * @param items the argument, a list of texts
     * @return this diagnostic, with that argument too
     * @throws IllegalArgumentException if the diagnostic has a text argument of that name
     */
    public Diagnostic withList(String name, List<String> items) {
        Map<String, List<String>> more = new LinkedHashMap<>(lists);
        more.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(items, "items"));
        return new Diagnostic(problem, arguments, offset, end, related, severity, more);
    }

    /**
     * @param name an argument's name
     * @return the list argument of that name, or an empty list
     */
    public List<String> list(String name) {
        return lists.getOrDefault(name, List.of());
    }

    /**
     * Returns this diagnostic with the given severity.
     *
     * @param severity the severity to apply
     * @return a diagnostic with {@code severity}
     */
    public Diagnostic withSeverity(Severity severity) {
        Objects.requireNonNull(severity, "severity");
        return this.severity == severity ? this
                : new Diagnostic(problem, arguments, offset, end, related, severity, lists);
    }

    /**
     * @return the problem in English
     */
    public String message() {
        return problem.message(arguments, lists);
    }
}

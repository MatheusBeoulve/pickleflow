package io.github.pickleflow.gherkin.api;

import io.github.pickleflow.gherkin.model.GherkinException;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.io.Serializable;
import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * Text that is not valid Gherkin: the first problem, with the line it goes wrong on, and every problem of the text
 * ({@link #issues()}), each with a code tools act on.
 *
 * @since 0.1.0
 */
public class GherkinSyntaxException extends GherkinException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * One problem of the text.
     *
     * @param code    what is wrong, a stable name such as {@code ROW_NOT_CLOSED} (the syntax module's {@code Problem}),
     *                or {@code SYNTAX} when it is not known
     * @param line    the 1-based line of the problem
     * @param column  the 1-based column of the problem, or {@code 0} if only its line is known
     * @param message what is wrong, in English
     */
    public record Issue(String code, int line, int column, String message) implements Serializable {

        /**
         * @throws NullPointerException if {@code code} or {@code message} is {@code null}
         */
        public Issue {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(message, "message");
        }
    }

    /** The text's source, or {@code null}. */
    private final @Nullable URI source;
    /** The 1-based line of the first problem. */
    private final int line;
    /** The 1-based column of the first problem, or {@code 0} if only its line is known. */
    private final int column;
    /** Every problem of the text, in order. */
    @SuppressWarnings("serial") // always a List.copyOf list, which serializes, of serializable issues
    private final List<Issue> issues;

    /**
     * One problem of unknown code and column.
     *
     * @param source  the file read, or {@code null}
     * @param line    the 1-based line of the problem
     * @param problem what is wrong
     */
    public GherkinSyntaxException(@Nullable URI source, int line, String problem) {
        this(source, line, 0, problem);
    }

    /**
     * @param source  the file read, or {@code null}
     * @param line    the 1-based line of the problem
     * @param column  the 1-based column of the problem, or {@code 0} if only its line is known
     * @param problem what is wrong
     */
    public GherkinSyntaxException(@Nullable URI source, int line, int column, String problem) {
        this(source, List.of(new Issue("SYNTAX", line, Math.max(column, 0), problem)));
    }

    /**
     * @param source the file read, or {@code null}
     * @param issues every problem of the text, the first one first
     * @throws IllegalArgumentException if there is none
     * @throws NullPointerException     if {@code issues} is or holds {@code null}
     */
    public GherkinSyntaxException(@Nullable URI source, List<Issue> issues) {
        super(message(source, issues));
        this.issues = List.copyOf(issues);
        Issue first = this.issues.get(0);
        this.source = source;
        this.line = first.line();
        this.column = Math.max(first.column(), 0);
    }

    private static String message(@Nullable URI source, List<Issue> issues) {
        if (issues.isEmpty()) {
            throw new IllegalArgumentException("A syntax exception reports at least one problem");
        }
        Issue first = issues.get(0);
        String more = issues.size() > 1 ? " (and " + (issues.size() - 1) + " more)" : "";
        return (source != null ? source + ":" : "line ") + first.line() + ": " + first.message() + more;
    }

    /**
     * @return every problem of the text, in order; the first is the one this exception's line and message give
     */
    public List<Issue> issues() {
        return issues;
    }

    /**
     * @return the text's source, or {@code null}
     */
    public @Nullable URI source() {
        return source;
    }

    /**
     * @return the 1-based line
     */
    public int line() {
        return line;
    }

    /**
     * @return the 1-based column of the problem, or {@code 0} if only its line is known
     */
    public int column() {
        return column;
    }
}

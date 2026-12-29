package io.github.pickleflow.platform.tree;

import io.github.pickleflow.gherkin.model.tag.MetaTagViolation;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.glue.model.api.JvmProblem;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What is wrong in a feature file as it binds to its glue, with the code tools act on: a Gherkin problem's
 * ({@code gherkin/STEP_AMBIGUOUS}) or one of {@link JvmProblem}'s ({@code jvm/TAG_POLICY_FAILED}).
 *
 * @param kind      what it does to the file
 * @param code      what it is, as {@code owner/NAME}
 * @param path      the file's path, such as {@code features/checkout.feature}; empty for a problem of the glue alone
 * @param line      the line it is on, from 1; 0 when it is on none
 * @param column    the column there, from 1; 0 when not known
 * @param message   what is wrong, in English, without where
 * @param arguments what describes it that is a text, as its code documents
 * @param lists     what describes it that is a list of texts, as its code documents
 */
public record BuildProblem(Kind kind, String code, String path, int line, int column, String message,
                           Map<String, String> arguments, Map<String, List<String>> lists) {

    /** What a problem does to its file. */
    public enum Kind {
        /** The file cannot run at all. */
        ERROR,
        /** The scenario it is in fails with it when it runs; the file's other scenarios run. */
        FAILING,
        /** The file runs: a step runs as pending, or with another keyword's definition. */
        WARNING
    }

    /**
     * Copies the arguments.
     */
    public BuildProblem {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(message, "message");
        arguments = Map.copyOf(arguments);
        lists = Map.copyOf(lists);
    }

    /**
     * @param kind    what it does to the file
     * @param problem a Gherkin problem
     * @param path    the file's path
     * @param line    its line
     * @param message what is wrong
     * @param texts   its text arguments
     * @param lists   its list arguments
     * @return the problem, coded as Gherkin codes it
     */
    public static BuildProblem of(Kind kind, Problem problem, String path, int line, String message,
                                  Map<String, String> texts, Map<String, List<String>> lists) {
        // as a Diagnostic does, so a run's arguments are the ones the catalog documents
        for (String name : texts.keySet()) {
            declared(problem, name, false);
        }
        for (String name : lists.keySet()) {
            declared(problem, name, true);
        }
        return new BuildProblem(kind, "gherkin/" + problem.name(), path, line, 0, message, texts, lists);
    }

    private static void declared(Problem problem, String name, boolean list) {
        if (problem.arguments().stream().noneMatch(argument -> argument.name().equals(name)
                && argument.list() == list)) {
            throw new IllegalArgumentException(problem + " declares no " + (list ? "list" : "text") + " argument '"
                    + name + "'");
        }
    }

    /**
     * @param kind    what it does to the file
     * @param problem a JVM problem
     * @param path    the file's path, or empty
     * @param line    its line, or 0
     * @param message what is wrong
     * @return the problem, with no arguments but its message
     */
    public static BuildProblem of(Kind kind, JvmProblem problem, String path, int line, String message) {
        return new BuildProblem(kind, problem.code(), path, line, 0, message, Map.of(), Map.of());
    }

    /**
     * A tag that does not bind to its {@code @Meta} type, coded as Gherkin codes it, such as
     * {@code gherkin/META_TAG_NOT_ALLOWED_HERE}.
     *
     * @param kind      what it does to the file
     * @param path      the file's path
     * @param violation what is wrong with the tag
     * @return the problem
     */
    public static BuildProblem of(Kind kind, String path, MetaTagViolation violation) {
        return new BuildProblem(kind, "gherkin/META_TAG_" + violation.kind().name(), path, violation.line(),
                violation.column(), "@" + violation.tag() + ": " + violation.message(),
                Map.of("tag", violation.tag()), Map.of());
    }

    /**
     * @return how bad it is as a diagnostic: a warning when the file still runs
     */
    public Diagnostic.Severity severity() {
        return kind == Kind.WARNING ? Diagnostic.Severity.WARNING : Diagnostic.Severity.ERROR;
    }

    /**
     * @param kind what it does to the file
     * @return this problem, doing that
     */
    public BuildProblem withKind(Kind kind) {
        return new BuildProblem(kind, code, path, line, column, message, arguments, lists);
    }

    /**
     * @return it as a line of text, where it is first, such as {@code features/pay.feature:11: …}
     */
    public String text() {
        if (path.isEmpty()) {
            return message;
        }
        return path + (line > 0 ? ":" + line + (column > 0 ? ":" + column : "") : "") + ": " + message;
    }

    @Override
    public String toString() {
        return text() + " [" + code + "]";
    }
}

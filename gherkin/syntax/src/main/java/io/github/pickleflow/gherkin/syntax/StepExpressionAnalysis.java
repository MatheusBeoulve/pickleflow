package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Portable editor support (highlighting, {@code {parameterType}} completions, and signature validation) for step
 * definition pattern strings such as {@code @Given("I have {int} items")}.
 *
 * @since 0.1.0
 */
public final class StepExpressionAnalysis {

    /** Highlight role within a step pattern. */
    public enum HighlightKind {
        /**
         * A parameter: a placeholder of one of the vocabulary's parameter types, such as {@code {int}}, in a step
         * expression, or an outermost capturing group in a regular expression. Step expressions have no other syntax:
         * every other character, {@code (}, {@code /} and {@code \} included, matches itself.
         */
        PARAMETER
    }

    /**
     * One non-overlapping highlight run within a step pattern string.
     *
     * @param kind   highlight kind
     * @param offset 0-based UTF-16 start offset in the pattern string
     * @param end    0-based UTF-16 end offset in the pattern string
     */
    public record Highlight(HighlightKind kind, int offset, int end) {

        /**
         * @throws NullPointerException     if {@code kind} is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Highlight {
            Objects.requireNonNull(kind, "kind");
            if (offset < 0 || end <= offset) {
                throw new IllegalArgumentException("Invalid highlight range: " + offset + ".." + end);
            }
        }
    }

    /**
     * A parameter type completion item inside a step pattern string.
     *
     * @param label         placeholder display label (e.g. {@code {int}})
     * @param insertText    placeholder text to insert
     * @param detail        target value type (e.g. {@code int}, {@code String})
     * @param documentation parameter description
     * @param offset        0-based UTF-16 start offset to replace
     * @param end           0-based UTF-16 end offset to replace
     */
    public record Completion(String label, String insertText, String detail, String documentation,
                             int offset, int end) {

        /**
         * @throws NullPointerException     if any string component is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Completion {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(insertText, "insertText");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(documentation, "documentation");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Invalid completion range: " + offset + ".." + end);
            }
        }
    }

    /**
     * A diagnostic issue found in a step definition pattern or signature.
     *
     * @param severity severity level
     * @param code     stable diagnostic code (e.g. {@code STEP_EXPRESSION_INVALID},
     *                 {@code STEP_PARAMETER_COUNT_MISMATCH})
     * @param message  human-readable message
     * @param offset   0-based UTF-16 start offset in the pattern string
     * @param end      0-based UTF-16 end offset in the pattern string
     */
    public record Issue(Diagnostic.Severity severity, String code, String message, int offset, int end) {

        /**
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Issue {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(message, "message");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Invalid issue range: " + offset + ".." + end);
            }
        }
    }

    private StepExpressionAnalysis() {}

    /**
     * Computes the parameters of a step pattern, read the way {@link StepMatcher} reads it: in a step expression each
     * placeholder of {@code parameterTypes}, the longest where several start at one place; in a regular expression
     * each outermost capturing group.
     *
     * @param pattern        step pattern text
     * @param patternKind    whether {@code pattern} is a step expression or a regular expression
     * @param parameterTypes the parameter types a step expression may use
     * @return highlight runs in ascending order
     */
    public static List<Highlight> highlights(String pattern, StepType.PatternKind patternKind,
                                             List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(patternKind, "patternKind");
        Objects.requireNonNull(parameterTypes, "parameterTypes");
        return patternKind == StepType.PatternKind.REGEX ? regexGroups(pattern)
                : placeholderRuns(pattern, parameterTypes);
    }

    private static List<Highlight> placeholderRuns(String pattern, List<ParameterTypeSchema> parameterTypes) {
        List<ParameterTypeSchema> longestFirst = new ArrayList<>(parameterTypes);
        longestFirst.sort(Comparator.comparingInt((ParameterTypeSchema type) -> type.placeholder().length())
                .reversed());
        List<Highlight> highlights = new ArrayList<>();
        int i = 0;
        while (i < pattern.length()) {
            ParameterTypeSchema found = null;
            for (ParameterTypeSchema type : longestFirst) {
                if (pattern.startsWith(type.placeholder(), i)) {
                    found = type;
                    break;
                }
            }
            if (found == null) {
                i++;
                continue;
            }
            highlights.add(new Highlight(HighlightKind.PARAMETER, i, i + found.placeholder().length()));
            i += found.placeholder().length();
        }
        return List.copyOf(highlights);
    }

    /** The outermost capturing groups of a regular expression, those {@link StepMatcher} passes as arguments. */
    private static List<Highlight> regexGroups(String pattern) {
        List<Highlight> highlights = new ArrayList<>();
        int depth = 0;
        int open = -1;
        boolean inClass = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\') {
                i++;
            } else if (inClass) {
                inClass = c != ']';
            } else if (c == '[') {
                inClass = true;
            } else if (c == '(') {
                boolean capturing = !pattern.startsWith("?", i + 1) || (pattern.startsWith("?<", i + 1)
                        && !pattern.startsWith("?<=", i + 1) && !pattern.startsWith("?<!", i + 1));
                if (depth == 0 && capturing) {
                    open = i;
                }
                if (depth > 0 || capturing) {
                    depth++;
                }
            } else if (c == ')' && depth > 0 && --depth == 0) {
                highlights.add(new Highlight(HighlightKind.PARAMETER, open, i + 1));
                open = -1;
            }
        }
        return List.copyOf(highlights);
    }

    /**
     * Computes {@code {parameterType}} completions when {@code offset} lies inside an open {@code {...}} placeholder.
     *
     * @param pattern        step pattern text
     * @param offset         0-based UTF-16 cursor offset in {@code pattern}
     * @param parameterTypes available parameter type schemas
     * @return matching completion items
     */
    public static List<Completion> completions(String pattern, int offset, List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(parameterTypes, "parameterTypes");
        if (offset < 0 || offset > pattern.length()) {
            return List.of();
        }
        int open = -1;
        for (int i = offset - 1; i >= 0; i--) {
            char c = pattern.charAt(i);
            if (c == '}') {
                return List.of();
            }
            if (c == '{') {
                open = i;
                break;
            }
        }
        if (open < 0) {
            return List.of();
        }
        int close = offset;
        while (close < pattern.length()) {
            char c = pattern.charAt(close);
            if (c == '}') {
                close++;
                break;
            }
            if (c == '{' || Character.isWhitespace(c)) {
                break;
            }
            close++;
        }
        String typed = pattern.substring(open, offset).toLowerCase(Locale.ROOT);
        String typedInner = typed.length() > 1 ? typed.substring(1) : "";
        List<Completion> items = new ArrayList<>();
        for (ParameterTypeSchema schema : parameterTypes) {
            String placeholder = schema.placeholder();
            String lower = placeholder.toLowerCase(Locale.ROOT);
            String lowerInner = lower.startsWith("{") && lower.endsWith("}")
                    ? lower.substring(1, lower.length() - 1)
                    : lower;
            if (typedInner.isEmpty() || lower.startsWith(typed) || lowerInner.startsWith(typedInner)) {
                items.add(new Completion(placeholder, placeholder, schema.type(), schema.description(), open, close));
            }
        }
        return List.copyOf(items);
    }

    /**
     * Validates a step pattern against {@code parameterTypes} and, when {@code methodParameterCount >= 0}, verifies
     * that the bound method takes the pattern's captures, plus at most one trailing parameter for the step's table or
     * DocString, of whatever type it converts to.
     *
     * @param pattern              step pattern string
     * @param patternKind          expression or regex pattern kind
     * @param parameterTypes       available parameter type schemas
     * @param methodParameterCount number of parameters of the step method, or {@code -1} to skip the count check
     * @return issues found
     */
    public static List<Issue> validate(String pattern,
                                       StepType.PatternKind patternKind,
                                       List<ParameterTypeSchema> parameterTypes,
                                       int methodParameterCount) {
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(patternKind, "patternKind");
        Objects.requireNonNull(parameterTypes, "parameterTypes");

        StepType synthetic = new StepType("check", StepType.Kind.ANY, pattern, patternKind, List.of(),
                StepType.Argument.NONE, "", "", "");
        StepMatcher matcher = StepMatcher.of(List.of(synthetic), parameterTypes);
        List<StepMatcher.InvalidStep> invalid = matcher.invalidSteps();
        if (!invalid.isEmpty()) {
            String reason = invalid.get(0).reason();
            return List.of(new Issue(Diagnostic.Severity.ERROR, "STEP_EXPRESSION_INVALID",
                    reason, 0, pattern.length()));
        }
        if (methodParameterCount >= 0) {
            int captures = StepMatcher.captures(synthetic, parameterTypes).size();
            if (methodParameterCount != captures && methodParameterCount != captures + 1) {
                String message = "Pattern captures " + captures
                        + (captures == 1 ? " argument" : " arguments")
                        + ", but step method takes " + methodParameterCount
                        + (methodParameterCount == 1 ? " parameter" : " parameters")
                        + " (expected " + captures + ", or " + (captures + 1) + " with a table or DocString)";
                return List.of(new Issue(Diagnostic.Severity.ERROR, "STEP_PARAMETER_COUNT_MISMATCH",
                        message, 0, pattern.length()));
            }
        }
        return List.of();
    }
}

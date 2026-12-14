package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Infers language-neutral step definition skeletons ({@link StepType.Kind}, Cucumber-style pattern, camelCase method
 * name, and typed parameters) from Gherkin steps. Host-language IDE plugins render a {@link Skeleton} into their own
 * source syntax (Java, Kotlin, TypeScript, etc.).
 *
 * @since 0.1.0
 */
public final class StepSnippets {

    private static final Set<String> KEYWORDS = Set.of(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue",
            "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "goto", "if",
            "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private",
            "protected", "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null");

    /** Language-neutral kind of parameter inferred for a step pattern. */
    public enum ParameterKind {
        /** Integer capture ({@code {int}}). */
        INT,
        /** Floating-point capture ({@code {double}}). */
        DECIMAL,
        /** Quoted string capture ({@code {string}}). */
        STRING,
        /** Trailing {@code DataTable} argument. */
        DATA_TABLE,
        /** Trailing {@code DocString} argument. */
        DOC_STRING
    }

    /**
     * One parameter of a generated step definition skeleton.
     *
     * @param name suggested identifier name
     * @param kind parameter kind
     */
    public record Parameter(String name, ParameterKind kind) {

        /**
         * @throws NullPointerException if any component is {@code null}
         */
        public Parameter {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(kind, "kind");
        }
    }

    /**
     * Language-neutral step definition signature derived from a Gherkin step.
     *
     * @param kind       step keyword kind ({@link StepType.Kind#GIVEN}, {@code WHEN}, {@code THEN}, or {@code ANY})
     * @param pattern    step expression pattern with {@code {int}}, {@code {double}}, and {@code {string}} captures
     * @param methodName valid camelCase method identifier suggestion
     * @param parameters inferred capture and trailing-argument parameters, in signature order
     */
    public record Skeleton(StepType.Kind kind, String pattern, String methodName, List<Parameter> parameters) {

        /**
         * @throws NullPointerException if any component is {@code null}
         */
        public Skeleton {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(pattern, "pattern");
            Objects.requireNonNull(methodName, "methodName");
            parameters = List.copyOf(Objects.requireNonNull(parameters, "parameters"));
        }
    }

    private StepSnippets() {}

    /**
     * Infers a step skeleton for the {@link NodeKind#STEP} containing {@code offset}, resolving {@code And}/{@code But}
     * against preceding steps in the same Background or Scenario.
     *
     * @param tree   a parsed syntax tree
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return the inferred skeleton, or empty when {@code offset} is not inside a step with step text
     */
    public static Optional<Skeleton> forStepAt(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        SyntaxNode stepNode = findStepNode(tree, offset);
        if (stepNode == null) {
            return Optional.empty();
        }
        SyntaxToken stepText = stepNode.token(TokenKind.STEP_TEXT);
        if (stepText == null) {
            return Optional.empty();
        }
        StepType.Kind kind = resolveStepKind(tree, stepNode);
        StepType.Argument trailing = stepNode.node(NodeKind.DATA_TABLE) != null
                ? StepType.Argument.DATA_TABLE
                : (stepNode.node(NodeKind.DOC_STRING) != null
                        ? StepType.Argument.DOC_STRING
                        : StepType.Argument.NONE);
        return Optional.of(forStep(kind, stepText.text(), trailing));
    }

    /**
     * Infers a step skeleton directly from step kind, raw step text, and optional trailing table/docstring argument.
     *
     * @param kind             step keyword kind
     * @param stepText         raw step text after the keyword
     * @param trailingArgument trailing argument kind ({@code DATA_TABLE}, {@code DOC_STRING}, or {@code NONE})
     * @return the inferred skeleton
     */
    public static Skeleton forStep(StepType.Kind kind, String stepText, StepType.Argument trailingArgument) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(stepText, "stepText");
        Objects.requireNonNull(trailingArgument, "trailingArgument");

        String trimmed = stepText.strip();
        StringBuilder pattern = new StringBuilder(trimmed.length());
        StringBuilder wordsSource = new StringBuilder(trimmed.length());
        List<Parameter> parameters = new ArrayList<>();
        int argIndex = 1;
        int len = trimmed.length();
        int i = 0;

        while (i < len) {
            char c = trimmed.charAt(i);
            if (c == '"' || c == '\'') {
                int close = findClosingQuote(trimmed, i, c);
                if (close > i) {
                    pattern.append("{string}");
                    parameters.add(new Parameter("arg" + argIndex++, ParameterKind.STRING));
                    wordsSource.append(' ');
                    i = close + 1;
                    continue;
                }
            }
            if ((c == '-' && i + 1 < len && isAsciiDigit(trimmed.charAt(i + 1)) && isBoundaryBefore(trimmed, i))
                    || (isAsciiDigit(c) && isBoundaryBefore(trimmed, i))) {
                NumberScan scan = scanNumber(trimmed, i);
                if (scan != null) {
                    if (scan.decimal()) {
                        pattern.append("{double}");
                        parameters.add(new Parameter("arg" + argIndex++, ParameterKind.DECIMAL));
                    } else {
                        pattern.append("{int}");
                        parameters.add(new Parameter("arg" + argIndex++, ParameterKind.INT));
                    }
                    wordsSource.append(' ');
                    i = scan.end();
                    continue;
                }
            }
            pattern.append(c);
            wordsSource.append(c);
            i++;
        }

        if (trailingArgument == StepType.Argument.DATA_TABLE) {
            parameters.add(new Parameter("dataTable", ParameterKind.DATA_TABLE));
        } else if (trailingArgument == StepType.Argument.DOC_STRING) {
            parameters.add(new Parameter("docString", ParameterKind.DOC_STRING));
        }

        String methodName = toCamelCaseIdentifier(wordsSource.toString());
        return new Skeleton(kind, pattern.toString(), methodName, parameters);
    }

    private record NumberScan(int end, boolean decimal) {}

    private static @Nullable NumberScan scanNumber(String text, int start) {
        int i = start;
        if (text.charAt(i) == '-') {
            i++;
        }
        int intStart = i;
        while (i < text.length() && isAsciiDigit(text.charAt(i))) {
            i++;
        }
        if (i == intStart) {
            return null;
        }
        boolean decimal = false;
        if (i + 1 < text.length() && text.charAt(i) == '.' && isAsciiDigit(text.charAt(i + 1))) {
            decimal = true;
            i++;
            do {
                i++;
            } while (i < text.length() && isAsciiDigit(text.charAt(i)));
        }
        if (i < text.length() && isWordChar(text.charAt(i))) {
            return null;
        }
        return new NumberScan(i, decimal);
    }

    private static boolean isBoundaryBefore(String text, int index) {
        if (index == 0) {
            return true;
        }
        char prev = text.charAt(index - 1);
        return !isWordChar(prev) && prev != '.';
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static int findClosingQuote(String text, int openIndex, char quote) {
        for (int i = openIndex + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (c == quote) {
                return i;
            }
        }
        return -1;
    }

    private static String toCamelCaseIdentifier(String source) {
        StringBuilder name = new StringBuilder();
        boolean capitalizeNext = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                if (name.isEmpty()) {
                    if (Character.isDigit(c)) {
                        name.append("step");
                        capitalizeNext = false;
                    }
                    name.append(Character.toLowerCase(c));
                } else if (capitalizeNext) {
                    name.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    name.append(Character.toLowerCase(c));
                }
            } else if (!name.isEmpty()) {
                capitalizeNext = true;
            }
        }
        if (name.isEmpty()) {
            return "step";
        }
        String candidate = name.toString();
        if (KEYWORDS.contains(candidate.toLowerCase(Locale.ROOT))) {
            return candidate + "Step";
        }
        return candidate;
    }

    private static @Nullable SyntaxNode findStepNode(SyntaxTree tree, int offset) {
        int[] candidates = offset > 0 ? new int[]{offset, offset - 1} : new int[]{offset};
        for (int at : candidates) {
            List<SyntaxNode> nodes = tree.nodesAt(at);
            for (int i = nodes.size() - 1; i >= 0; i--) {
                if (nodes.get(i).kind() == NodeKind.STEP) {
                    return nodes.get(i);
                }
            }
        }
        return null;
    }

    private static StepType.Kind resolveStepKind(SyntaxTree tree, SyntaxNode targetStep) {
        List<SyntaxNode> path = tree.nodesAt(targetStep.offset());
        SyntaxNode container = null;
        for (int i = path.size() - 1; i >= 0; i--) {
            NodeKind kind = path.get(i).kind();
            if (kind == NodeKind.SCENARIO || kind == NodeKind.BACKGROUND) {
                container = path.get(i);
                break;
            }
        }
        if (container == null) {
            SyntaxToken token = targetStep.keyword();
            return toStepTypeKind(token != null ? token.kind().stepKeyword() : null);
        }
        StepKeyword effective = null;
        for (SyntaxElement child : container.rawChildren()) {
            if (!(child instanceof SyntaxNode step) || step.kind() != NodeKind.STEP) {
                continue;
            }
            SyntaxToken kw = step.keyword();
            StepKeyword raw = kw != null ? kw.kind().stepKeyword() : null;
            if (raw == StepKeyword.GIVEN || raw == StepKeyword.WHEN || raw == StepKeyword.THEN) {
                effective = raw;
            }
            if (step == targetStep) {
                if (raw == StepKeyword.STAR) {
                    return StepType.Kind.ANY;
                }
                if (raw == StepKeyword.AND || raw == StepKeyword.BUT) {
                    return effective != null ? toStepTypeKind(effective) : StepType.Kind.GIVEN;
                }
                return toStepTypeKind(raw);
            }
        }
        return StepType.Kind.GIVEN;
    }

    private static StepType.Kind toStepTypeKind(@Nullable StepKeyword keyword) {
        if (keyword == null) {
            return StepType.Kind.ANY;
        }
        return switch (keyword) {
            case GIVEN -> StepType.Kind.GIVEN;
            case WHEN -> StepType.Kind.WHEN;
            case THEN -> StepType.Kind.THEN;
            case AND, BUT, STAR -> StepType.Kind.ANY;
        };
    }
}

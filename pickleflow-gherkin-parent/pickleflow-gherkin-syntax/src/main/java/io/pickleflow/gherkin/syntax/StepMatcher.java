package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Portable matcher for {@link StepType} definitions (Cucumber Expressions and regular expressions), shared across
 * JVM and WebAssembly editors without reflection or classpath discovery.
 *
 * @since 1.0.0
 */
public final class StepMatcher {

    /**
     * One captured step argument range in the document's text.
     *
     * @param offset   start UTF-16 offset in the document text, inclusive
     * @param end      end UTF-16 offset in the document text, exclusive
     * @param name     parameter name; may be empty if unnamed
     * @param typeName parameter type display name; may be empty if unknown
     */
    public record ArgumentSpan(int offset, int end, String name, String typeName) {

        /**
         * Validates argument span bounds and non-null metadata.
         *
         * @throws NullPointerException     if {@code name} or {@code typeName} is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is invalid
         */
        public ArgumentSpan {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(typeName, "typeName");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }
    }

    /**
     * One step definition match against a step's text, with captured argument spans.
     *
     * @param stepType  the matched step definition
     * @param arguments captured argument spans in pattern order
     * @param offset    step text start UTF-16 offset in the document
     * @param end       step text end UTF-16 offset in the document
     */
    public record Match(StepType stepType, List<ArgumentSpan> arguments, int offset, int end) {

        /**
         * Validates match fields and range bounds.
         *
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is invalid
         */
        public Match {
            Objects.requireNonNull(stepType, "stepType");
            arguments = List.copyOf(Objects.requireNonNull(arguments, "arguments"));
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }
    }

    /** A compiled step definition; {@code pattern} is {@code null} when it cannot compile, for {@code problem}. */
    private record CompiledStep(StepType stepType, @Nullable Pattern pattern, List<String> paramNames,
                                List<String> paramTypes, List<String> captures, @Nullable String problem) {

        static CompiledStep invalid(StepType stepType, String problem) {
            return new CompiledStep(stepType, null, List.of(), List.of(), List.of(), problem);
        }
    }

    private static final Map<String, ParameterTypeSchema> BUILT_IN_PARAMETERS = builtInParameters();
    private static final StepMatcher EMPTY = new StepMatcher(List.of());

    private final List<CompiledStep> compiled;

    private StepMatcher(List<CompiledStep> compiled) {
        this.compiled = compiled;
    }

    /**
     * Returns an empty matcher with no step definitions.
     *
     * @return the empty matcher
     */
    public static StepMatcher empty() {
        return EMPTY;
    }

    /**
     * Compiles {@code stepTypes} with built-in and custom {@code parameterTypes}.
     *
     * @param stepTypes      step definitions to compile
     * @param parameterTypes custom parameter types overriding or extending built-in Cucumber Expression types
     * @return an immutable matcher
     */
    public static StepMatcher of(List<StepType> stepTypes, List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(stepTypes, "stepTypes");
        Objects.requireNonNull(parameterTypes, "parameterTypes");
        if (stepTypes.isEmpty()) {
            return EMPTY;
        }
        Map<String, ParameterTypeSchema> parameters = parameters(parameterTypes);
        List<CompiledStep> compiled = new ArrayList<>(stepTypes.size());
        for (StepType stepType : stepTypes) {
            compiled.add(compile(Objects.requireNonNull(stepType, "stepType"), parameters));
        }
        return new StepMatcher(List.copyOf(compiled));
    }

    /**
     * Returns the parameter type each capture of {@code stepType}'s pattern takes, in order: the name between the
     * braces of a Cucumber Expression parameter ({@code ""} for {@code {}}), or {@code ""} for each group of a regular
     * expression. Unlike {@link #of}, which quietly never matches a pattern it cannot compile, this reports it, so
     * build tools can reject the step definition.
     *
     * @param stepType       step definition to compile
     * @param parameterTypes custom parameter types overriding or extending built-in Cucumber Expression types
     * @return capture parameter type names in order
     * @throws IllegalArgumentException with the reason when the pattern cannot be compiled
     */
    public static List<String> captures(StepType stepType, List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(stepType, "stepType");
        Objects.requireNonNull(parameterTypes, "parameterTypes");
        CompiledStep step = compile(stepType, parameters(parameterTypes));
        if (step.problem() != null) {
            throw new IllegalArgumentException(step.problem());
        }
        return step.captures();
    }

    /**
     * Returns whether this matcher holds no step definitions.
     *
     * @return {@code true} when empty
     */
    public boolean isEmpty() {
        return compiled.isEmpty();
    }

    /**
     * Matches {@code stepText} against compiled step definitions compatible with {@code effectiveKeyword}.
     *
     * @param effectiveKeyword resolved step keyword ({@code GIVEN}, {@code WHEN}, {@code THEN}), or {@code null} for
     *                         unrestricted bullet steps ({@code *})
     * @param stepText         step text after the keyword and separating space
     * @param stepTextOffset   0-based UTF-16 offset where {@code stepText} begins in the document
     * @return matching step definitions with captured argument spans, in declaration order
     */
    public List<Match> match(@Nullable StepKeyword effectiveKeyword, String stepText, int stepTextOffset) {
        Objects.requireNonNull(stepText, "stepText");
        if (compiled.isEmpty() || stepTextOffset < 0) {
            return List.of();
        }
        List<Match> matches = new ArrayList<>();
        int stepEnd = stepTextOffset + stepText.length();
        for (CompiledStep step : compiled) {
            if (step.pattern() == null || !step.stepType().kind().matches(effectiveKeyword)) {
                continue;
            }
            Matcher matcher = step.pattern().matcher(stepText);
            if (!matcher.matches()) {
                continue;
            }
            List<ArgumentSpan> args = extractArguments(step, matcher, stepTextOffset);
            matches.add(new Match(step.stepType(), args, stepTextOffset, stepEnd));
        }
        return matches.isEmpty() ? List.of() : List.copyOf(matches);
    }

    private static List<ArgumentSpan> extractArguments(CompiledStep step, Matcher matcher, int stepTextOffset) {
        int count = matcher.groupCount();
        if (count == 0) {
            return List.of();
        }
        StepType type = step.stepType();
        List<ArgumentSpan> args = new ArrayList<>(count);
        if (type.patternKind() == StepType.PatternKind.EXPRESSION) {
            int expected = step.paramNames().size();
            int limit = Math.min(count, expected);
            for (int g = 1; g <= limit; g++) {
                int start = matcher.start(g);
                int end = matcher.end(g);
                if (start >= 0 && end >= start) {
                    args.add(new ArgumentSpan(stepTextOffset + start, stepTextOffset + end,
                            step.paramNames().get(g - 1), step.paramTypes().get(g - 1)));
                }
            }
            return args;
        }
        List<StepType.Parameter> declared = type.parameters();
        for (int g = 1; g <= count; g++) {
            int start = matcher.start(g);
            int end = matcher.end(g);
            if (start >= 0 && end >= start) {
                int idx = g - 1;
                String name = idx < declared.size() && !declared.get(idx).name().isEmpty()
                        ? declared.get(idx).name() : "arg" + idx;
                String typeName = idx < declared.size() ? declared.get(idx).typeName() : "";
                args.add(new ArgumentSpan(stepTextOffset + start, stepTextOffset + end, name, typeName));
            }
        }
        return args;
    }

    private static Map<String, ParameterTypeSchema> parameters(List<ParameterTypeSchema> parameterTypes) {
        Map<String, ParameterTypeSchema> parameters = new HashMap<>(BUILT_IN_PARAMETERS);
        for (ParameterTypeSchema custom : parameterTypes) {
            Objects.requireNonNull(custom, "parameterType");
            parameters.put(custom.name(), custom);
        }
        return parameters;
    }

    private static CompiledStep compile(StepType stepType, Map<String, ParameterTypeSchema> parameters) {
        if (stepType.patternKind() == StepType.PatternKind.REGEX) {
            try {
                Pattern pattern = Pattern.compile(stepType.pattern());
                List<String> captures = new ArrayList<>();
                for (int g = pattern.matcher("").groupCount(); g > 0; g--) {
                    captures.add("");
                }
                return new CompiledStep(stepType, pattern, List.of(), List.of(), List.copyOf(captures), null);
            } catch (PatternSyntaxException e) {
                return CompiledStep.invalid(stepType, "Invalid regular expression '" + stepType.pattern() + "': "
                        + e.getDescription());
            }
        }
        return compileExpression(stepType, parameters);
    }

    private static CompiledStep compileExpression(StepType stepType, Map<String, ParameterTypeSchema> parameters) {
        String expr = stepType.pattern();
        int len = expr.length();
        StringBuilder regex = new StringBuilder(len * 2);
        List<String> paramNames = new ArrayList<>();
        List<String> paramTypes = new ArrayList<>();
        List<String> captures = new ArrayList<>();
        int paramIndex = 0;

        int i = 0;
        while (i < len) {
            char c = expr.charAt(i);
            if (Character.isWhitespace(c)) {
                appendRegexEscaped(regex, c);
                i++;
                continue;
            }
            if (c == '\\') {
                if (i + 1 >= len) {
                    return CompiledStep.invalid(stepType, "Dangling '\\' in step expression '" + expr + "'");
                }
                appendRegexEscaped(regex, expr.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '{') {
                int close = findClosingBrace(expr, i + 1);
                if (close < 0) {
                    return CompiledStep.invalid(stepType, "Unclosed '{' in step expression '" + expr + "'");
                }
                String paramName = expr.substring(i + 1, close);
                ParameterTypeSchema paramType = parameters.get(paramName);
                if (paramType == null) {
                    return CompiledStep.invalid(stepType,
                            "Unknown parameter type '{" + paramName + "}' in step expression '" + expr + "'");
                }
                appendParameterPattern(regex, paramType);
                paramNames.add(resolveParamName(stepType, paramIndex, paramName));
                paramTypes.add(resolveParamTypeName(stepType, paramIndex, paramType.typeName()));
                captures.add(paramName);
                paramIndex++;
                i = close + 1;
                continue;
            }
            // Contiguous non-whitespace run: supports (optional) and word1/word2 alternations
            int runEnd = findWordRunEnd(expr, i);
            String runProblem = appendWordRun(regex, expr, i, runEnd);
            if (runProblem != null) {
                return CompiledStep.invalid(stepType, runProblem + " in step expression '" + expr + "'");
            }
            i = runEnd;
        }

        try {
            Pattern compiled = Pattern.compile(regex.toString());
            return new CompiledStep(stepType, compiled, List.copyOf(paramNames), List.copyOf(paramTypes),
                    List.copyOf(captures), null);
        } catch (PatternSyntaxException e) {
            return CompiledStep.invalid(stepType, "Invalid step expression '" + expr + "': " + e.getDescription());
        }
    }

    private static int findClosingBrace(String expr, int from) {
        int i = from;
        while (i < expr.length()) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == '}') {
                return i;
            }
            if (c == '{') {
                return -1;
            }
            i++;
        }
        return -1;
    }

    private static int findWordRunEnd(String expr, int from) {
        int i = from;
        while (i < expr.length()) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i = Math.min(expr.length(), i + 2);
                continue;
            }
            if (Character.isWhitespace(c) || c == '{') {
                break;
            }
            i++;
        }
        return i;
    }

    /** Appends one word run; returns why it cannot, or {@code null}. */
    private static @Nullable String appendWordRun(StringBuilder out, String expr, int from, int to) {
        List<String> alternatives = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean hasSlash = false;
        int i = from;
        while (i < to) {
            char c = expr.charAt(i);
            if (c == '\\') {
                if (i + 1 >= to) {
                    return "Dangling '\\'";
                }
                appendRegexEscaped(current, expr.charAt(i + 1));
                i += 2;
                continue;
            }
            if (c == '/') {
                hasSlash = true;
                alternatives.add(current.toString());
                current.setLength(0);
                i++;
                continue;
            }
            if (c == '(') {
                int close = findClosingParen(expr, i + 1, to);
                if (close < 0) {
                    return "Unclosed '('";
                }
                current.append("(?:");
                if (!appendOptionalBody(current, expr, i + 1, close)) {
                    return "Dangling '\\' in an optional";
                }
                current.append(")?");
                i = close + 1;
                continue;
            }
            if (c == ')') {
                return "Unmatched ')'";
            }
            appendRegexEscaped(current, c);
            i++;
        }
        alternatives.add(current.toString());

        boolean validAlternation = hasSlash && alternatives.stream().noneMatch(String::isEmpty);
        if (validAlternation) {
            out.append("(?:");
            for (int a = 0; a < alternatives.size(); a++) {
                if (a > 0) {
                    out.append('|');
                }
                out.append(alternatives.get(a));
            }
            out.append(')');
        } else if (hasSlash) {
            for (int a = 0; a < alternatives.size(); a++) {
                if (a > 0) {
                    out.append('/');
                }
                out.append(alternatives.get(a));
            }
        } else {
            out.append(alternatives.get(0));
        }
        return null;
    }

    private static int findClosingParen(String expr, int from, int limit) {
        int i = from;
        while (i < limit) {
            char c = expr.charAt(i);
            if (c == '\\') {
                i += 2;
                continue;
            }
            if (c == ')') {
                return i;
            }
            if (c == '(') {
                return -1;
            }
            i++;
        }
        return -1;
    }

    private static boolean appendOptionalBody(StringBuilder out, String expr, int from, int to) {
        int i = from;
        while (i < to) {
            char c = expr.charAt(i);
            if (c == '\\') {
                if (i + 1 >= to) {
                    return false;
                }
                appendRegexEscaped(out, expr.charAt(i + 1));
                i += 2;
                continue;
            }
            appendRegexEscaped(out, c);
            i++;
        }
        return true;
    }

    private static void appendParameterPattern(StringBuilder out, ParameterTypeSchema parameterType) {
        out.append("((?:<[^>\r\n]+>|");
        List<String> regexps = parameterType.regexps();
        for (int i = 0; i < regexps.size(); i++) {
            if (i > 0) {
                out.append('|');
            }
            out.append("(?:");
            appendNonCapturing(out, regexps.get(i));
            out.append(')');
        }
        out.append("))");
    }

    private static void appendNonCapturing(StringBuilder out, String regexp) {
        boolean inCharClass = false;
        int len = regexp.length();
        for (int i = 0; i < len; i++) {
            char c = regexp.charAt(i);
            if (c == '\\' && i + 1 < len) {
                out.append(c).append(regexp.charAt(i + 1));
                i++;
                continue;
            }
            if (c == '[' && !inCharClass) {
                inCharClass = true;
                out.append(c);
                continue;
            }
            if (c == ']' && inCharClass) {
                inCharClass = false;
                out.append(c);
                continue;
            }
            if (c == '(' && !inCharClass) {
                if (i + 1 < len && regexp.charAt(i + 1) == '?') {
                    out.append(c);
                } else {
                    out.append("(?:");
                }
                continue;
            }
            out.append(c);
        }
    }

    private static void appendRegexEscaped(StringBuilder out, char c) {
        switch (c) {
            case '.', '*', '+', '?', '^', '$', '|', '(', ')', '[', ']', '{', '}', '\\' -> out.append('\\').append(c);
            default -> out.append(c);
        }
    }

    private static String resolveParamName(StepType stepType, int index, String exprName) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).name().isEmpty()) {
            return declared.get(index).name();
        }
        return exprName.isEmpty() ? "arg" + index : exprName;
    }

    private static String resolveParamTypeName(StepType stepType, int index, String paramTypeName) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).typeName().isEmpty()) {
            return declared.get(index).typeName();
        }
        return paramTypeName;
    }

    private static Map<String, ParameterTypeSchema> builtInParameters() {
        Map<String, ParameterTypeSchema> map = new HashMap<>();
        registerBuiltIn(map, "int", "-?\\d+", "int");
        registerBuiltIn(map, "byte", "-?\\d+", "byte");
        registerBuiltIn(map, "short", "-?\\d+", "short");
        registerBuiltIn(map, "long", "-?\\d+", "long");
        registerBuiltIn(map, "biginteger", "-?\\d+", "BigInteger");
        String floating = "-?(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?";
        registerBuiltIn(map, "float", floating, "float");
        registerBuiltIn(map, "double", floating, "double");
        registerBuiltIn(map, "bigdecimal", floating, "BigDecimal");
        registerBuiltIn(map, "word", "[^\\s]+", "String");
        registerBuiltIn(map, "string",
                List.of("\"(?:[^\"\\\\]*(?:\\\\.[^\"\\\\]*)*)\"", "'(?:[^'\\\\]*(?:\\\\.[^'\\\\]*)*)'"),
                "String");
        map.put("", new ParameterTypeSchema("anonymous", List.of(".+"), "Object", ""));
        return Map.copyOf(map);
    }

    private static void registerBuiltIn(Map<String, ParameterTypeSchema> map, String name, String regexp, String typeName) {
        map.put(name, new ParameterTypeSchema(name, List.of(regexp), typeName, ""));
    }

    private static void registerBuiltIn(Map<String, ParameterTypeSchema> map, String name, List<String> regexps,
                                        String typeName) {
        map.put(name, new ParameterTypeSchema(name, regexps, typeName, ""));
    }
}

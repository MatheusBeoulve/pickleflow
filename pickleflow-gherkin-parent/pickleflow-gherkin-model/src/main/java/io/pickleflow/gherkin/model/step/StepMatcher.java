package io.pickleflow.gherkin.model.step;

import io.pickleflow.gherkin.model.StepKeyword;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Matches step text against {@link StepType} definitions. It lives beside the step definitions so editors (on the JVM
 * or in WebAssembly), build tools and the runtime all agree on which definition a step matches and what it passes.
 * It needs no reflection or classpath discovery.
 *
 * <p>A {@linkplain StepType.PatternKind#EXPRESSION step expression} is literal text in which the
 * {@linkplain ParameterTypeSchema#placeholder() placeholders} of the given parameter types stand for values. Where
 * placeholders start at the same place, the longest wins ({@code $integer} over {@code $int}), and a name that nothing
 * closes, as in {@code $name}, reads whole: {@code $intx} is no {@code $int} followed by {@code x}. Text written the
 * way the parameter types write theirs but naming none ({@code {missing}} when they are written {@code {name}},
 * {@code $missing} when {@code $name}) is a mistake: the definition {@linkplain #invalidSteps() cannot compile}. Each
 * placeholder passes one argument, whose value is its type's {@linkplain ParameterTypeSchema#valueGroup() value group}.
 * Every parameter also matches an outline placeholder such as {@code <count>}, whole, so steps of a Scenario Outline
 * match before their examples are filled in.</p>
 *
 * <p>A regular expression passes one argument per outermost capturing group: a group inside another is part of that
 * argument. An optional group that took no part in the match still passes its argument, {@linkplain Argument#matched()
 * unmatched}, so a definition always passes as many arguments as it captures.</p>
 *
 * @since 0.1.0
 */
public final class StepMatcher {

    /**
     * A range of text, counted as the {@code stepTextOffset} given to {@link StepMatcher#match} counts.
     *
     * @param offset start UTF-16 offset, inclusive
     * @param end    end UTF-16 offset, exclusive
     */
    public record Span(int offset, int end) {

        /**
         * @throws IllegalArgumentException if {@code [offset, end)} is not a range
         */
        public Span {
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }
    }

    /**
     * One argument a step passes its definition.
     *
     * @param name     the parameter's declared name, else its parameter type's name ({@code arg0}, {@code arg1}, ... for
     *                 a regular expression's groups)
     * @param typeName the parameter's declared type name, else its parameter type's {@link ParameterTypeSchema#type()}
     *                 ({@code ""} for a regular expression's groups)
     * @param text     what it matched, or {@code null} when it took no part in the match
     * @param value    the part of {@code text} that is its value, or {@code null} with {@code text}
     */
    public record Argument(String name, String typeName, @Nullable Span text, @Nullable Span value) {

        /**
         * @throws NullPointerException     if {@code name} or {@code typeName} is {@code null}
         * @throws IllegalArgumentException if only one of {@code text} and {@code value} is {@code null}, or
         *                                  {@code value} is not within {@code text}
         */
        public Argument {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(typeName, "typeName");
            if ((text == null) != (value == null)) {
                throw new IllegalArgumentException("An argument has both its text and its value, or neither");
            }
            if (text != null && value != null && (value.offset() < text.offset() || value.end() > text.end())) {
                throw new IllegalArgumentException("The value " + value + " is not within its text " + text);
            }
        }

        /**
         * @return whether it took part in the match; an optional regular expression group may not
         */
        public boolean matched() {
            return text != null;
        }
    }

    /**
     * One step definition matching a step's text, with the arguments it passes.
     *
     * @param stepType  the matched step definition
     * @param arguments one for each capture of its pattern, in order
     * @param offset    step text start UTF-16 offset, the {@code stepTextOffset} given to {@link StepMatcher#match}
     * @param end       step text end UTF-16 offset
     */
    public record Match(StepType stepType, List<Argument> arguments, int offset, int end) {

        /**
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

    /**
     * A step definition that cannot compile, which never matches.
     *
     * @param stepType the step definition
     * @param reason   why, such as an unknown parameter type or an invalid regular expression
     */
    public record InvalidStep(StepType stepType, String reason) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public InvalidStep {
            Objects.requireNonNull(stepType, "stepType");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * Where an argument's groups are in a compiled pattern: the group of its text, and the groups that may hold its
     * value, one per regular expression alternative; none when the whole text is the value.
     */
    private record Capture(String name, String typeName, String parameterType, int group, List<Integer> valueGroups) {
    }

    /** A compiled step definition; {@code pattern} is {@code null} when it cannot compile, for {@code problem}. */
    private record CompiledStep(StepType stepType, @Nullable Pattern pattern, List<Capture> captures,
                                @Nullable String problem) {

        static CompiledStep invalid(StepType stepType, String problem) {
            return new CompiledStep(stepType, null, List.of(), problem);
        }
    }

    /**
     * How a set of parameter types writes placeholders: the types, longest placeholder first, and the frames around
     * their names (braces, or a dollar sign and nothing) that tell a mistyped placeholder from text.
     */
    private record Notation(List<ParameterTypeSchema> types, List<Frame> frames) {
    }

    /** What a placeholder writes before and after its parameter type's name. */
    private record Frame(String prefix, String suffix) {
    }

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
     * Compiles {@code stepTypes}, whose step expressions may use the placeholders of {@code parameterTypes}. A definition
     * that cannot compile never matches; {@link #invalidSteps()} says why.
     *
     * @param stepTypes      step definitions to compile
     * @param parameterTypes every parameter type step expressions may use, such as a vocabulary's; none are built in
     * @return an immutable matcher
     * @throws IllegalArgumentException if two parameter types share a placeholder
     */
    public static StepMatcher of(List<StepType> stepTypes, List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(stepTypes, "stepTypes");
        Notation notation = notation(Objects.requireNonNull(parameterTypes, "parameterTypes"));
        if (stepTypes.isEmpty()) {
            return EMPTY;
        }
        List<CompiledStep> compiled = new ArrayList<>(stepTypes.size());
        for (StepType stepType : stepTypes) {
            compiled.add(compile(Objects.requireNonNull(stepType, "stepType"), notation));
        }
        return new StepMatcher(List.copyOf(compiled));
    }

    /**
     * Returns the parameter type each capture of {@code stepType}'s pattern takes, in order: the
     * {@linkplain ParameterTypeSchema#name() name} of each placeholder of a step expression, or {@code ""} for each
     * outermost capturing group of a regular expression. Unlike {@link #of}, which never matches a pattern it cannot
     * compile, this throws, so build tools can reject the step definition.
     *
     * @param stepType       step definition to compile
     * @param parameterTypes every parameter type step expressions may use; none are built in
     * @return capture parameter type names in order
     * @throws IllegalArgumentException with the reason when the pattern cannot be compiled, or if two parameter types
     *                                  share a placeholder
     */
    public static List<String> captures(StepType stepType, List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(stepType, "stepType");
        CompiledStep step = compile(stepType, notation(Objects.requireNonNull(parameterTypes, "parameterTypes")));
        if (step.problem() != null) {
            throw new IllegalArgumentException(step.problem());
        }
        return step.captures().stream().map(Capture::parameterType).toList();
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
     * @return the step definitions that cannot compile, and why, in declaration order; they never match
     */
    public List<InvalidStep> invalidSteps() {
        List<InvalidStep> invalid = new ArrayList<>();
        for (CompiledStep step : compiled) {
            if (step.problem() != null) {
                invalid.add(new InvalidStep(step.stepType(), step.problem()));
            }
        }
        return List.copyOf(invalid);
    }

    /**
     * Matches {@code stepText} against compiled step definitions compatible with {@code effectiveKeyword}.
     *
     * @param effectiveKeyword resolved step keyword ({@code GIVEN}, {@code WHEN}, {@code THEN}), or {@code null} for
     *                         unrestricted bullet steps ({@code *})
     * @param stepText         step text after the keyword and separating space
     * @param stepTextOffset   0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0} to count
     *                         from the step text
     * @return matching step definitions with their arguments, in declaration order
     */
    public List<Match> match(@Nullable StepKeyword effectiveKeyword, String stepText, int stepTextOffset) {
        Objects.requireNonNull(stepText, "stepText");
        if (compiled.isEmpty() || stepTextOffset < 0) {
            return List.of();
        }
        List<Match> matches = new ArrayList<>();
        int stepEnd = stepTextOffset + stepText.length();
        for (CompiledStep step : compiled) {
            Pattern pattern = step.pattern();
            if (pattern == null || !step.stepType().kind().matches(effectiveKeyword)) {
                continue;
            }
            Matcher matcher = pattern.matcher(stepText);
            if (!matcher.matches()) {
                continue;
            }
            matches.add(new Match(step.stepType(), arguments(step, matcher, stepTextOffset), stepTextOffset, stepEnd));
        }
        return matches.isEmpty() ? List.of() : List.copyOf(matches);
    }

    private static List<Argument> arguments(CompiledStep step, Matcher matcher, int stepTextOffset) {
        List<Argument> arguments = new ArrayList<>(step.captures().size());
        for (Capture capture : step.captures()) {
            int start = matcher.start(capture.group());
            if (start < 0) {
                arguments.add(new Argument(capture.name(), capture.typeName(), null, null));
                continue;
            }
            Span text = new Span(stepTextOffset + start, stepTextOffset + matcher.end(capture.group()));
            Span value = text;
            for (int group : capture.valueGroups()) {
                if (matcher.start(group) >= 0) {
                    value = new Span(stepTextOffset + matcher.start(group), stepTextOffset + matcher.end(group));
                    break;
                }
            }
            arguments.add(new Argument(capture.name(), capture.typeName(), text, value));
        }
        return arguments;
    }

    /**
     * The parameter types, longest placeholder first, keeping their order otherwise, and the frames of their
     * placeholders.
     */
    private static Notation notation(List<ParameterTypeSchema> parameterTypes) {
        List<ParameterTypeSchema> sorted = new ArrayList<>(parameterTypes.size());
        Set<String> placeholders = new HashSet<>();
        Set<Frame> frames = new LinkedHashSet<>();
        for (ParameterTypeSchema parameterType : parameterTypes) {
            Objects.requireNonNull(parameterType, "parameterType");
            String placeholder = parameterType.placeholder();
            if (!placeholders.add(placeholder)) {
                throw new IllegalArgumentException("Two parameter types use the placeholder " + placeholder);
            }
            sorted.add(parameterType);
            int name = placeholder.indexOf(parameterType.name(), 1);
            if (name > 0) {
                frames.add(new Frame(placeholder.substring(0, name),
                        placeholder.substring(name + parameterType.name().length())));
            }
        }
        sorted.sort(Comparator.comparingInt((ParameterTypeSchema type) -> type.placeholder().length()).reversed());
        return new Notation(List.copyOf(sorted), List.copyOf(frames));
    }

    private static CompiledStep compile(StepType stepType, Notation notation) {
        if (stepType.patternKind() == StepType.PatternKind.REGEX) {
            try {
                Pattern pattern = Pattern.compile(stepType.pattern());
                List<Integer> groups = outermostGroups(stepType.pattern(), pattern.matcher("").groupCount());
                List<StepType.Parameter> declared = stepType.parameters();
                List<Capture> captures = new ArrayList<>(groups.size());
                for (int index = 0; index < groups.size(); index++) {
                    String name = index < declared.size() && !declared.get(index).name().isEmpty()
                            ? declared.get(index).name() : "arg" + index;
                    String typeName = index < declared.size() ? declared.get(index).typeName() : "";
                    captures.add(new Capture(name, typeName, "", groups.get(index), List.of()));
                }
                return new CompiledStep(stepType, pattern, List.copyOf(captures), null);
            } catch (PatternSyntaxException e) {
                return CompiledStep.invalid(stepType, "Invalid regular expression '" + stepType.pattern() + "': "
                        + e.getDescription());
            }
        }
        return compileExpression(stepType, notation);
    }

    private static CompiledStep compileExpression(StepType stepType, Notation notation) {
        String expr = stepType.pattern();
        StringBuilder regex = new StringBuilder(expr.length() * 2);
        List<Capture> captures = new ArrayList<>();
        int groups = 0;
        int i = 0;
        while (i < expr.length()) {
            ParameterTypeSchema parameter = placeholderAt(expr, i, notation.types());
            String openName = openNameAt(expr, i, notation.frames());
            if (openName != null && (parameter == null || openName.length() > parameter.placeholder().length())) {
                return CompiledStep.invalid(stepType,
                        "Unknown parameter type '" + openName + "' in step expression '" + expr + "'");
            }
            if (parameter == null) {
                String unknown = closedNameAt(expr, i, notation.frames());
                if (unknown != null) {
                    return CompiledStep.invalid(stepType,
                            "Unknown parameter type '" + unknown + "' in step expression '" + expr + "'");
                }
                appendRegexEscaped(regex, expr.charAt(i));
                i++;
                continue;
            }
            int group = ++groups;
            List<Integer> valueGroups = new ArrayList<>();
            regex.append("((?:<[^>\r\n]+>");
            for (String alternative : parameter.regexps()) {
                regex.append("|(?:");
                if (!appendParameterRegexp(regex, alternative, parameter.valueGroup())) {
                    return CompiledStep.invalid(stepType, "Parameter type " + parameter.name() + " has no group "
                            + parameter.valueGroup() + " in its regular expression '" + alternative + "'");
                }
                if (parameter.valueGroup() > 0) {
                    valueGroups.add(++groups);
                }
                regex.append(')');
            }
            regex.append("))");
            int index = captures.size();
            captures.add(new Capture(resolveParamName(stepType, index, parameter.name()),
                    resolveParamTypeName(stepType, index, parameter.type()), parameter.name(), group,
                    List.copyOf(valueGroups)));
            i += parameter.placeholder().length();
        }
        try {
            return new CompiledStep(stepType, Pattern.compile(regex.toString()), List.copyOf(captures), null);
        } catch (PatternSyntaxException e) {
            return CompiledStep.invalid(stepType, "Invalid step expression '" + expr + "': " + e.getDescription());
        }
    }

    /** The parameter type whose placeholder starts at {@code at}, the longest if several do, or {@code null}. */
    private static @Nullable ParameterTypeSchema placeholderAt(String expr, int at, List<ParameterTypeSchema> types) {
        for (ParameterTypeSchema parameter : types) {
            if (expr.startsWith(parameter.placeholder(), at)) {
                return parameter;
            }
        }
        return null;
    }

    /**
     * The longest name at {@code at} written after the prefix of a frame that closes with nothing, {@code $name} say: a
     * letter followed by letters, digits and {@code _}. It is {@code null} when there is none.
     */
    private static @Nullable String openNameAt(String expr, int at, List<Frame> frames) {
        String longest = null;
        for (Frame frame : frames) {
            int start = at + frame.prefix().length();
            if (!frame.suffix().isEmpty() || !expr.startsWith(frame.prefix(), at) || start >= expr.length()
                    || !Character.isLetter(expr.charAt(start))) {
                continue;
            }
            int end = start;
            while (end < expr.length() && (Character.isLetterOrDigit(expr.charAt(end)) || expr.charAt(end) == '_')) {
                end++;
            }
            if (longest == null || end - at > longest.length()) {
                longest = expr.substring(at, end);
            }
        }
        return longest;
    }

    /**
     * The text at {@code at} written as a placeholder of a frame that closes, {@code {name}} say, or {@code null}: a
     * name of letters, digits, {@code _}, {@code -} and {@code .} between its prefix and suffix.
     */
    private static @Nullable String closedNameAt(String expr, int at, List<Frame> frames) {
        for (Frame frame : frames) {
            if (frame.suffix().isEmpty() || !expr.startsWith(frame.prefix(), at)) {
                continue;
            }
            int start = at + frame.prefix().length();
            int end = start;
            while (end < expr.length() && isClosedNameChar(expr.charAt(end))) {
                end++;
            }
            if (end > start && expr.startsWith(frame.suffix(), end)) {
                return expr.substring(at, end + frame.suffix().length());
            }
        }
        return null;
    }

    private static boolean isClosedNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    /**
     * Appends {@code regexp} with each of its capturing groups made non-capturing, but for the {@code keep}th, which
     * stays capturing (none when {@code keep} is {@code 0}).
     *
     * @return whether it had the {@code keep}th group
     */
    private static boolean appendParameterRegexp(StringBuilder out, String regexp, int keep) {
        boolean kept = keep == 0;
        int number = 0;
        int classDepth = 0;
        int len = regexp.length();
        for (int i = 0; i < len; i++) {
            char c = regexp.charAt(i);
            if (c == '\\' && i + 1 < len) {
                if (regexp.charAt(i + 1) == 'Q') {
                    int quoteEnd = regexp.indexOf("\\E", i + 2);
                    int stop = quoteEnd < 0 ? len : quoteEnd + 2;
                    out.append(regexp, i, stop);
                    i = stop - 1;
                } else {
                    out.append(c).append(regexp.charAt(i + 1));
                    i++;
                }
                continue;
            }
            if (classDepth > 0) {
                if (c == '[') {
                    classDepth++;
                } else if (c == ']') {
                    classDepth--;
                }
                out.append(c);
                continue;
            }
            if (c == '[') {
                classDepth = 1;
                int next = i + 1;
                if (next < len && regexp.charAt(next) == '^') {
                    next++;
                }
                if (next < len && regexp.charAt(next) == ']') {
                    next++;
                }
                out.append(regexp, i, next);
                i = next - 1;
                continue;
            }
            if (c == '(') {
                int nameEnd = isNamedGroup(regexp, i) ? regexp.indexOf('>', i + 3) : -1;
                boolean capturing = nameEnd > 0 || i + 1 >= len || regexp.charAt(i + 1) != '?';
                if (!capturing) {
                    out.append(c);
                    continue;
                }
                number++;
                if (nameEnd > 0) {
                    i = nameEnd;
                }
                if (number == keep) {
                    out.append('(');
                    kept = true;
                } else {
                    out.append("(?:");
                }
                continue;
            }
            out.append(c);
        }
        return kept;
    }

    /** Whether the {@code (} at {@code at} opens a named capturing group, {@code (?<name>...)}. */
    private static boolean isNamedGroup(String regex, int at) {
        return at + 3 < regex.length() && regex.charAt(at + 1) == '?' && regex.charAt(at + 2) == '<'
                && regex.charAt(at + 3) != '=' && regex.charAt(at + 3) != '!';
    }

    /**
     * The numbers of {@code regex}'s capturing groups that no other capturing group encloses, in order. Should reading
     * it count other than {@code groupCount} groups, every group counts.
     */
    static List<Integer> outermostGroups(String regex, int groupCount) {
        List<Integer> outermost = new ArrayList<>();
        ArrayDeque<Boolean> open = new ArrayDeque<>();
        int capturingDepth = 0;
        int number = 0;
        int classDepth = 0;
        int len = regex.length();
        for (int i = 0; i < len; i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                if (i + 1 < len && regex.charAt(i + 1) == 'Q') {
                    int quoteEnd = regex.indexOf("\\E", i + 2);
                    i = quoteEnd < 0 ? len : quoteEnd + 1;
                } else {
                    i++;
                }
                continue;
            }
            if (classDepth > 0) {
                if (c == '[') {
                    classDepth++;
                } else if (c == ']') {
                    classDepth--;
                }
                continue;
            }
            if (c == '[') {
                classDepth = 1;
                int next = i + 1;
                if (next < len && regex.charAt(next) == '^') {
                    next++;
                }
                if (next < len && regex.charAt(next) == ']') {
                    next++;
                }
                i = next - 1;
                continue;
            }
            if (c == '(') {
                boolean capturing = i + 1 >= len || regex.charAt(i + 1) != '?' || isNamedGroup(regex, i);
                if (capturing) {
                    number++;
                    if (capturingDepth == 0) {
                        outermost.add(number);
                    }
                    capturingDepth++;
                }
                open.push(capturing);
            } else if (c == ')' && !open.isEmpty() && open.pop()) {
                capturingDepth--;
            }
        }
        if (number != groupCount) {
            outermost.clear();
            for (int group = 1; group <= groupCount; group++) {
                outermost.add(group);
            }
        }
        return List.copyOf(outermost);
    }

    private static void appendRegexEscaped(StringBuilder out, char c) {
        switch (c) {
            case '.', '*', '+', '?', '^', '$', '|', '(', ')', '[', ']', '{', '}', '\\' -> out.append('\\').append(c);
            default -> out.append(c);
        }
    }

    private static String resolveParamName(StepType stepType, int index, String parameterTypeName) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).name().isEmpty()) {
            return declared.get(index).name();
        }
        return parameterTypeName;
    }

    private static String resolveParamTypeName(StepType stepType, int index, String paramTypeName) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).typeName().isEmpty()) {
            return declared.get(index).typeName();
        }
        return paramTypeName;
    }
}

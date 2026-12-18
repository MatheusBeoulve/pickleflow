package io.pickleflow.gherkin.model.step;

import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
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
 * way the placeholders are but none of them ({@code {missing}} when they are written {@code {name}}, {@code $missing}
 * when {@code $name}) is a mistake: the definition {@linkplain #invalidSteps() cannot compile}. Each
 * placeholder passes one argument, whose value is its type's {@linkplain ParameterTypeSchema#valueGroup() value group}.
 * {@linkplain #match(StepKeyword, String, int, boolean) In an outline}, every parameter also matches an outline
 * placeholder such as {@code <count>}, whole, so its steps match before their examples are filled in.</p>
 *
 * <p>A regular expression passes one argument per outermost capturing group: a group inside another is part of that
 * argument. An optional group that took no part in the match still passes its argument, {@linkplain Argument#matched()
 * unmatched}, so a definition always passes as many arguments as it captures.</p>
 *
 * <p>Step definitions may come from untrusted vocabularies, so a definition that takes more than
 * {@value #MATCH_BUDGET} character reads to match one step counts as not matching it: a pathological regular expression
 * such as {@code (a+)+$} cannot hang an editor or a run.</p>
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
     * @param name     the parameter's declared name, else its parameter type's placeholder, such as {@code {int}}
     *                 ({@code arg0}, {@code arg1}, ... for a regular expression's groups)
     * @param type     the parameter's declared type, else its parameter type's {@link ParameterTypeSchema#type()}
     *                 ({@code ""} for a regular expression's undeclared groups)
     * @param escape   its parameter type's {@link ParameterTypeSchema#escape() escape}, {@code ""} for none
     * @param text     what it matched, or {@code null} when it took no part in the match
     * @param value    the part of {@code text} that is its value, escapes and all, or {@code null} with {@code text}
     */
    public record Argument(String name, String type, String escape, @Nullable Span text, @Nullable Span value) {

        /**
         * @throws NullPointerException     if {@code name}, {@code type} or {@code escape} is {@code null}
         * @throws IllegalArgumentException if only one of {@code text} and {@code value} is {@code null}, or
         *                                  {@code value} is not within {@code text}
         */
        public Argument {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(escape, "escape");
            if (escape.length() > 1) {
                throw new IllegalArgumentException("An escape is one character or none");
            }
            if (text != null && value != null) {
                if (value.offset() < text.offset() || value.end() > text.end()) {
                    throw new IllegalArgumentException("The value " + value + " is not within its text " + text);
                }
            } else if (text != null || value != null) {
                throw new IllegalArgumentException("An argument has both its text and its value, or neither");
            }
        }

        /**
         * @return whether it took part in the match; an optional regular expression group may not
         */
        public boolean matched() {
            return text != null;
        }

        /**
         * @param text the text the spans count in: the document, or the step text when matched from {@code 0}
         * @return the value, each escape dropped and the character after it kept as itself (a last escape with nothing
         *         after it stays), ready for converting to the parameter's type; {@code null} when it took no part in
         *         the match
         */
        public @Nullable String valueIn(String text) {
            Objects.requireNonNull(text, "text");
            Span span = value;
            if (span == null) {
                return null;
            }
            String raw = text.substring(span.offset(), span.end());
            if (escape.isEmpty() || raw.indexOf(escape.charAt(0)) < 0) {
                return raw;
            }
            char mark = escape.charAt(0);
            StringBuilder out = new StringBuilder(raw.length());
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == mark && i + 1 < raw.length()) {
                    i++;
                    c = raw.charAt(i);
                }
                out.append(c);
            }
            return out.toString();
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
     * A step definition that a step's text matches but for the values of some of its parameters, which their parameter
     * types do not accept, such as {@code I add ab-1} for {@code I add {sku}} whose {@code {sku}} takes
     * {@code [A-Z]{3}-\d{4}}.
     *
     * @param stepType the step definition
     * @param rejected the values its parameter types do not accept, in order; never empty
     */
    public record NearMiss(StepType stepType, List<Rejected> rejected) {

        /**
         * @throws NullPointerException     if a component is {@code null}
         * @throws IllegalArgumentException if {@code rejected} is empty
         */
        public NearMiss {
            Objects.requireNonNull(stepType, "stepType");
            rejected = List.copyOf(Objects.requireNonNull(rejected, "rejected"));
            if (rejected.isEmpty()) {
                throw new IllegalArgumentException("a near miss rejects at least one value");
            }
        }
    }

    /**
     * What a step {@linkplain #resolve resolves} to: the definitions it matches, and whether they are for another
     * keyword than the step's, which no definition for its own keyword matching lets it run with.
     *
     * @param matches      the matching definitions, in declaration order; empty when none matches
     * @param otherKeyword whether {@code matches} are for another keyword than the step's
     */
    public record Resolution(List<Match> matches, boolean otherKeyword) {

        /**
         * @throws NullPointerException if {@code matches} is {@code null}
         */
        public Resolution {
            matches = List.copyOf(Objects.requireNonNull(matches, "matches"));
        }
    }

    /**
     * A value of a step that its parameter's type does not accept.
     *
     * @param name          the parameter's name
     * @param parameterType the parameter type, whose regular expressions the value does not match
     * @param value         the value, as the step writes it
     * @param text          where the value is, counted as the {@code stepTextOffset} given counts
     */
    public record Rejected(String name, ParameterTypeSchema parameterType, String value, Span text) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Rejected {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(parameterType, "parameterType");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * Where an argument's groups are in a compiled pattern: the group of its text, and the groups that may hold its
     * value, one per regular expression alternative; none when the whole text is the value. A step expression's also
     * has its parameter type, and the pattern of the texts that type accepts, for {@linkplain #nearMisses near
     * misses}.
     */
    private record Capture(String name, String type, String parameterType, String escape, int group,
                           List<Integer> valueGroups, @Nullable ParameterTypeSchema parameter,
                           @Nullable Pattern accepts) {
    }

    /**
     * A compiled step definition: {@code outline} also matches outline placeholders, {@code plain} does not. Both are
     * {@code null} when it cannot compile, for {@code problem}. {@code loose} matches its literal text with any value
     * for each parameter, group per parameter, for {@linkplain #nearMisses near misses}; {@code null} for a regular
     * expression, or a step expression with too little literal text to tell a near miss from another step.
     */
    private record CompiledStep(StepType stepType, @Nullable Pattern outline, @Nullable Pattern plain,
                                @Nullable Pattern loose, List<Capture> captures, @Nullable String problem) {

        static CompiledStep invalid(StepType stepType, String problem) {
            return new CompiledStep(stepType, null, null, null, List.of(), problem);
        }
    }

    /** How many letters and digits a step expression's literal text needs for its near misses to count. */
    private static final int NEAR_MISS_LITERAL = 3;

    /** The step text, read through a budget of character reads, so a runaway regular expression gives up. */
    private static final class BudgetedText implements CharSequence {

        private final String text;
        private int left;

        BudgetedText(String text) {
            this.text = text;
            this.left = MATCH_BUDGET;
        }

        @Override
        public char charAt(int index) {
            if (--left < 0) {
                throw new OverBudget();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.subSequence(start, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** Thrown, without a stack trace, when a match runs out of its budget. */
    private static final class OverBudget extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        OverBudget() {
            super("over budget", null, false, false);
        }
    }

    /**
     * How a set of parameter types writes placeholders: the types, longest placeholder first, and the marks around the
     * names in their placeholders (braces, or a dollar sign and nothing) that tell a mistyped placeholder from text.
     */
    private record Notation(List<ParameterTypeSchema> types, List<Frame> frames) {
    }

    /** What a placeholder writes before and after the name in it. */
    private record Frame(String prefix, String suffix) {
    }

    /** Internal sentinel substituted for closed {@link ValueSyntax} spans when matching step expressions. */
    private static final char VALUE_SPAN_MARKER = '\uE000';

    /** How many characters matching one step against one definition may read. */
    public static final int MATCH_BUDGET = 1_000_000;

    private static final StepMatcher EMPTY = new StepMatcher(List.of(), ValueSyntax.DEFAULT);

    private final List<CompiledStep> compiled;
    private final Map<StepType, CompiledStep> byStep;
    private final ValueSyntax valueSyntax;

    private StepMatcher(List<CompiledStep> compiled, ValueSyntax valueSyntax) {
        this.compiled = compiled;
        Map<StepType, CompiledStep> byStep = new HashMap<>(compiled.size() * 2);
        for (CompiledStep step : compiled) {
            byStep.putIfAbsent(step.stepType(), step);
        }
        this.byStep = Map.copyOf(byStep);
        this.valueSyntax = valueSyntax;
    }

    /**
     * Returns the parameter type each capture of one of this matcher's step definitions takes, in order, as compiled
     * once with the matcher: what {@link #captures(StepType, List)} gives, without compiling the pattern again.
     *
     * @param stepType one of the step definitions this matcher was made of
     * @return the placeholder, or {@code ""}, of each capture, in order; empty when it is none of this matcher's, or its
     *         pattern cannot compile
     */
    public Optional<List<String>> captures(StepType stepType) {
        CompiledStep step = byStep.get(Objects.requireNonNull(stepType, "stepType"));
        if (step == null || step.problem() != null) {
            return Optional.empty();
        }
        return Optional.of(step.captures().stream().map(Capture::parameterType).toList());
    }

    /**
     * Step text normalized for step-expression matching by replacing each closed {@link ValueSpan} with
     * {@link #VALUE_SPAN_MARKER}, plus tables mapping each index back to the original {@code stepText} offsets.
     */
    private static final class PreparedMatch {

        private final String matchText;
        private final int[] origStart;
        private final int[] origEnd;

        private PreparedMatch(String matchText, int[] origStart, int[] origEnd) {
            this.matchText = matchText;
            this.origStart = origStart;
            this.origEnd = origEnd;
        }

        String matchText() {
            return matchText;
        }

        int startOffset(int pos) {
            return origStart[pos];
        }

        int endOffset(int startPos, int endPos) {
            return endPos <= startPos ? origStart[startPos] : origEnd[endPos - 1];
        }
    }

    /**
     * Returns the definitions of {@code matches} that run a step whose scenario they all apply to: of several, those
     * narrowed to the scenario (by a filter such as {@link StepType#where()}) specialize those that apply everywhere,
     * so only the narrowed ones are left; when none is, all of them are. Two narrowed definitions that both apply are
     * still both left, and so still ambiguous.
     *
     * @param matches  the definitions a step matches, all applying to its scenario
     * @param narrowed whether a definition is narrowed to some scenarios
     * @return the definitions that may run the step
     */
    public static List<Match> specialized(List<Match> matches, Predicate<StepType> narrowed) {
        if (matches.size() <= 1) {
            return matches;
        }
        List<Match> kept = matches.stream().filter(match -> narrowed.test(match.stepType())).toList();
        return kept.isEmpty() ? matches : kept;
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
     * Compiles {@code stepTypes}, whose step expressions may use the placeholders of {@code parameterTypes}, using
     * {@link ValueSyntax#DEFAULT} to recognize runtime placeholders and expressions in step arguments.
     *
     * @param stepTypes      step definitions to compile
     * @param parameterTypes every parameter type step expressions may use, such as a vocabulary's; none are built in
     * @return an immutable matcher
     * @throws IllegalArgumentException if two parameter types share a placeholder
     */
    public static StepMatcher of(List<StepType> stepTypes, List<ParameterTypeSchema> parameterTypes) {
        return of(stepTypes, parameterTypes, ValueSyntax.DEFAULT);
    }

    /**
     * Compiles {@code stepTypes}, whose step expressions may use the placeholders of {@code parameterTypes}, letting
     * parameter slots match runtime placeholders and expressions defined by {@code valueSyntax}. A definition that
     * cannot compile never matches; {@link #invalidSteps()} says why.
     *
     * @param stepTypes      step definitions to compile
     * @param parameterTypes every parameter type step expressions may use, such as a vocabulary's; none are built in
     * @param valueSyntax    delimiter rules for runtime placeholders and expressions in step text
     * @return an immutable matcher
     * @throws IllegalArgumentException if two parameter types share a placeholder
     */
    public static StepMatcher of(List<StepType> stepTypes, List<ParameterTypeSchema> parameterTypes,
                                 ValueSyntax valueSyntax) {
        Objects.requireNonNull(stepTypes, "stepTypes");
        Objects.requireNonNull(valueSyntax, "valueSyntax");
        Notation notation = notation(Objects.requireNonNull(parameterTypes, "parameterTypes"));
        if (stepTypes.isEmpty()) {
            return EMPTY;
        }
        List<CompiledStep> compiled = new ArrayList<>(stepTypes.size());
        for (StepType stepType : stepTypes) {
            compiled.add(compile(Objects.requireNonNull(stepType, "stepType"), notation));
        }
        return new StepMatcher(List.copyOf(compiled), valueSyntax);
    }

    /**
     * Returns the parameter type each capture of {@code stepType}'s pattern takes, in order: each
     * {@linkplain ParameterTypeSchema#placeholder() placeholder} of a step expression, or {@code ""} for each outermost
     * capturing group of a regular expression. Unlike {@link #of}, which never matches a pattern it cannot
     * compile, this throws, so build tools can reject the step definition.
     *
     * @param stepType       step definition to compile
     * @param parameterTypes every parameter type step expressions may use; none are built in
     * @return the placeholder, or {@code ""}, of each capture, in order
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
     * Matches the text of a step that is in no outline, so {@code <count>} is plain text, against compiled step
     * definitions compatible with {@code effectiveKeyword}.
     *
     * @param effectiveKeyword resolved step keyword ({@code GIVEN}, {@code WHEN}, {@code THEN}), or {@code null} for
     *                         unrestricted bullet steps ({@code *})
     * @param stepText         step text after the keyword and separating space
     * @param stepTextOffset   0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0} to count
     *                         from the step text
     * @return matching step definitions with their arguments, in declaration order
     */
    public List<Match> match(@Nullable StepKeyword effectiveKeyword, String stepText, int stepTextOffset) {
        return match(effectiveKeyword, stepText, stepTextOffset, false);
    }

    /**
     * Matches {@code stepText} against compiled step definitions compatible with {@code effectiveKeyword}.
     *
     * @param effectiveKeyword resolved step keyword ({@code GIVEN}, {@code WHEN}, {@code THEN}), or {@code null} for
     *                         unrestricted bullet steps ({@code *})
     * @param stepText         step text after the keyword and separating space
     * @param stepTextOffset   0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0} to count
     *                         from the step text
     * @param inOutline        whether the step is in a Scenario Outline whose examples are not filled in, so each
     *                         parameter also matches an outline placeholder such as {@code <count>}
     * @return matching step definitions with their arguments, in declaration order
     */
    public List<Match> match(@Nullable StepKeyword effectiveKeyword, String stepText, int stepTextOffset,
                             boolean inOutline) {
        Objects.requireNonNull(stepText, "stepText");
        if (compiled.isEmpty() || stepTextOffset < 0) {
            return List.of();
        }
        List<Match> matches = new ArrayList<>();
        int stepEnd = stepTextOffset + stepText.length();
        boolean preparedComputed = false;
        PreparedMatch prepared = null;
        for (CompiledStep step : compiled) {
            Pattern pattern = inOutline ? step.outline() : step.plain();
            if (pattern == null || !step.stepType().kind().matches(effectiveKeyword)) {
                continue;
            }
            PreparedMatch mapping = null;
            String candidate = stepText;
            if (step.stepType().patternKind() == StepType.PatternKind.EXPRESSION) {
                if (!preparedComputed) {
                    prepared = prepareMatch(stepText, valueSyntax);
                    preparedComputed = true;
                }
                if (prepared != null) {
                    mapping = prepared;
                    candidate = prepared.matchText();
                }
            }
            Matcher matcher = pattern.matcher(new BudgetedText(candidate));
            try {
                if (!matcher.matches()) {
                    continue;
                }
            } catch (OverBudget e) {
                continue;
            }
            matches.add(new Match(step.stepType(), arguments(step, matcher, mapping, stepTextOffset),
                    stepTextOffset, stepEnd));
        }
        return matches.isEmpty() ? List.of() : List.copyOf(matches);
    }

    /**
     * Resolves a step as editors, build tools and the runtime all do: the definitions for its keyword that
     * {@code applies} keeps; when there are none, those for any other keyword that it keeps, which the step runs with
     * although they are for another keyword.
     *
     * @param effectiveKeyword resolved step keyword ({@code GIVEN}, {@code WHEN}, {@code THEN}), or {@code null} for
     *                         unrestricted bullet steps ({@code *})
     * @param stepText         step text after the keyword and separating space
     * @param stepTextOffset   0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0} to count
     *                         from the step text
     * @param inOutline        whether each parameter also matches an outline placeholder such as {@code <count>}
     * @param applies          whether a definition applies where the step is, such as its {@link StepType#where()}
     *                         taking the step's scenario
     * @return what the step resolves to
     */
    public Resolution resolve(@Nullable StepKeyword effectiveKeyword, String stepText, int stepTextOffset,
                              boolean inOutline, Predicate<StepType> applies) {
        Objects.requireNonNull(applies, "applies");
        List<Match> forKeyword = applying(match(effectiveKeyword, stepText, stepTextOffset, inOutline), applies);
        if (!forKeyword.isEmpty() || effectiveKeyword == null) {
            return new Resolution(forKeyword, false);
        }
        List<Match> any = applying(match(null, stepText, stepTextOffset, inOutline), applies);
        return new Resolution(any, !any.isEmpty());
    }

    private static List<Match> applying(List<Match> matches, Predicate<StepType> applies) {
        if (matches.isEmpty()) {
            return matches;
        }
        List<Match> kept = new ArrayList<>(matches.size());
        for (Match match : matches) {
            if (applies.test(match.stepType())) {
                kept.add(match);
            }
        }
        return kept.size() == matches.size() ? matches : List.copyOf(kept);
    }

    /**
     * The step definitions that {@code applies} keeps that {@code stepText} would match but for values their
     * parameter types do not accept, for telling why a step that {@linkplain #resolve resolves} to no definition does
     * not: those rejecting the fewest values, in declaration order. Under any keyword, as a step runs with a definition
     * for another keyword too; a regular expression is never a near miss, as nothing tells its parameters from its
     * text, nor a step expression with fewer than {@value #NEAR_MISS_LITERAL} letters and digits outside its
     * parameters, which would nearly match most steps. Outline and runtime placeholders are accepted.
     *
     * @param stepText       step text after the keyword and separating space
     * @param stepTextOffset 0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0} to count
     *                       from the step text
     * @param applies        whether a definition applies where the step is
     * @return the near misses, empty when there is none
     */
    public List<NearMiss> nearMisses(String stepText, int stepTextOffset, Predicate<StepType> applies) {
        Objects.requireNonNull(stepText, "stepText");
        Objects.requireNonNull(applies, "applies");
        if (compiled.isEmpty() || stepTextOffset < 0) {
            return List.of();
        }
        List<NearMiss> fewest = new ArrayList<>();
        for (CompiledStep step : compiled) {
            if (step.loose() == null || !applies.test(step.stepType())) {
                continue;
            }
            List<Rejected> rejected = rejected(step, stepText, stepTextOffset);
            if (rejected.isEmpty()) {
                continue;
            }
            if (!fewest.isEmpty() && rejected.size() > fewest.get(0).rejected().size()) {
                continue;
            }
            if (!fewest.isEmpty() && rejected.size() < fewest.get(0).rejected().size()) {
                fewest.clear();
            }
            fewest.add(new NearMiss(step.stepType(), rejected));
        }
        return fewest.isEmpty() ? List.of() : List.copyOf(fewest);
    }

    /**
     * The values of {@code stepText} that the parameter types of {@code stepType}, one of this matcher's definitions,
     * reject, where its literal text is {@code stepText}'s: what makes it a {@linkplain #nearMisses near miss}. Cheaper
     * than {@link #nearMisses} when the definition is known, such as the one an outline step matched as written, whose
     * rows may fill in values its types reject.
     *
     * @param stepType       one of this matcher's step definitions
     * @param stepText       step text after the keyword and separating space
     * @param stepTextOffset 0-based UTF-16 offset where {@code stepText} begins in the document, or {@code 0}
     * @return the rejected values; empty when there is none, the literal text differs, or the definition cannot nearly
     *         match
     */
    public List<Rejected> rejected(StepType stepType, String stepText, int stepTextOffset) {
        Objects.requireNonNull(stepType, "stepType");
        Objects.requireNonNull(stepText, "stepText");
        if (stepTextOffset < 0) {
            return List.of();
        }
        for (CompiledStep step : compiled) {
            if (step.stepType().equals(stepType)) {
                return rejected(step, stepText, stepTextOffset);
            }
        }
        return List.of();
    }

    private List<Rejected> rejected(CompiledStep step, String stepText, int stepTextOffset) {
        Pattern loose = step.loose();
        if (loose == null) {
            return List.of();
        }
        PreparedMatch prepared = prepareMatch(stepText, valueSyntax);
        Matcher matcher = loose.matcher(new BudgetedText(prepared != null ? prepared.matchText() : stepText));
        try {
            if (!matcher.matches()) {
                return List.of();
            }
        } catch (OverBudget e) {
            return List.of();
        }
        List<Rejected> rejected = new ArrayList<>();
        for (int index = 0; index < step.captures().size(); index++) {
            Capture capture = step.captures().get(index);
            ParameterTypeSchema parameter = capture.parameter();
            Pattern accepts = capture.accepts();
            if (parameter == null || accepts == null || acceptsWithin(accepts, matcher.group(index + 1))) {
                continue;
            }
            int start = matcher.start(index + 1);
            int end = matcher.end(index + 1);
            int textStart = prepared != null ? prepared.startOffset(start) : start;
            int textEnd = prepared != null ? prepared.endOffset(start, end) : end;
            rejected.add(new Rejected(capture.name(), parameter, stepText.substring(textStart, textEnd),
                    new Span(stepTextOffset + textStart, stepTextOffset + textEnd)));
        }
        return rejected.isEmpty() ? List.of() : List.copyOf(rejected);
    }

    /** Whether {@code accepts} matches {@code value} whole, within the match budget. */
    private static boolean acceptsWithin(Pattern accepts, String value) {
        try {
            return accepts.matcher(new BudgetedText(value)).matches();
        } catch (OverBudget e) {
            return false;
        }
    }

    private static @Nullable PreparedMatch prepareMatch(String stepText, ValueSyntax valueSyntax) {
        if (stepText.indexOf(VALUE_SPAN_MARKER) >= 0) {
            return null;
        }
        List<ValueSpan> rawSpans = valueSyntax.find(stepText);
        if (rawSpans.isEmpty()) {
            return null;
        }
        List<ValueSpan> closed = new ArrayList<>(rawSpans.size());
        for (ValueSpan span : rawSpans) {
            if (span.closed() && span.end() > span.start()) {
                closed.add(span);
            }
        }
        if (closed.isEmpty()) {
            return null;
        }
        StringBuilder out = new StringBuilder(stepText.length());
        int[] origStart = new int[stepText.length() + 1];
        int[] origEnd = new int[stepText.length()];
        int orig = 0;
        int outIdx = 0;
        int spanIdx = 0;
        while (orig < stepText.length()) {
            if (spanIdx < closed.size() && orig == closed.get(spanIdx).start()) {
                ValueSpan span = closed.get(spanIdx++);
                out.append(VALUE_SPAN_MARKER);
                origStart[outIdx] = span.start();
                origEnd[outIdx] = span.end();
                outIdx++;
                orig = span.end();
            } else {
                out.append(stepText.charAt(orig));
                origStart[outIdx] = orig;
                origEnd[outIdx] = orig + 1;
                outIdx++;
                orig++;
            }
        }
        origStart[outIdx] = stepText.length();
        return new PreparedMatch(out.toString(), origStart, origEnd);
    }

    private static List<Argument> arguments(CompiledStep step, Matcher matcher, @Nullable PreparedMatch mapping,
                                            int stepTextOffset) {
        List<Argument> arguments = new ArrayList<>(step.captures().size());
        for (Capture capture : step.captures()) {
            int start = matcher.start(capture.group());
            if (start < 0) {
                arguments.add(new Argument(capture.name(), capture.type(), capture.escape(), null, null));
                continue;
            }
            int end = matcher.end(capture.group());
            int textStart = mapping != null ? mapping.startOffset(start) : start;
            int textEnd = mapping != null ? mapping.endOffset(start, end) : end;
            Span text = new Span(stepTextOffset + textStart, stepTextOffset + textEnd);
            Span value = text;
            for (int group : capture.valueGroups()) {
                int vStart = matcher.start(group);
                if (vStart >= 0) {
                    int vEnd = matcher.end(group);
                    int mappedStart = mapping != null ? mapping.startOffset(vStart) : vStart;
                    int mappedEnd = mapping != null ? mapping.endOffset(vStart, vEnd) : vEnd;
                    value = new Span(stepTextOffset + mappedStart, stepTextOffset + mappedEnd);
                    break;
                }
            }
            arguments.add(new Argument(capture.name(), capture.type(), capture.escape(), text, value));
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
            Frame frame = frameOf(placeholder);
            if (frame != null) {
                frames.add(frame);
            }
        }
        sorted.sort(Comparator.comparingInt((ParameterTypeSchema type) -> type.placeholder().length()).reversed());
        return new Notation(List.copyOf(sorted), List.copyOf(frames));
    }

    /**
     * The marks around the name in {@code placeholder}: what comes before its first letter, digit or {@code _}, and
     * after its last. It is {@code null} when nothing comes before, as in {@code NUM}, or no name is between, as in
     * {@code {}}.
     */
    private static @Nullable Frame frameOf(String placeholder) {
        int start = 0;
        while (start < placeholder.length() && !isNameChar(placeholder.charAt(start))) {
            start++;
        }
        int end = placeholder.length();
        while (end > start && !isNameChar(placeholder.charAt(end - 1))) {
            end--;
        }
        return start == 0 || start == end ? null : new Frame(placeholder.substring(0, start), placeholder.substring(end));
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    private static CompiledStep compile(StepType stepType, Notation notation) {
        if (stepType.patternKind() == StepType.PatternKind.REGEX) {
            try {
                Pattern pattern = Pattern.compile(stepType.pattern());
                List<Integer> groups = Regexps.outermostGroups(stepType.pattern(), pattern.matcher("").groupCount());
                List<Capture> captures = regexCaptures(groups, stepType.parameters(), stepType.pattern(),
                        notation.types());
                return new CompiledStep(stepType, pattern, pattern, null, captures, null);
            } catch (PatternSyntaxException e) {
                return CompiledStep.invalid(stepType, "Invalid regular expression '" + stepType.pattern() + "': "
                        + e.getDescription());
            }
        }
        return compileExpression(stepType, notation);
    }

    private static List<Capture> regexCaptures(List<Integer> groups, List<StepType.Parameter> declared,
                                               String pattern, List<ParameterTypeSchema> parameterTypes) {
        Map<Integer, String> sources = Regexps.outermostGroupSources(pattern);
        List<Capture> captures = new ArrayList<>(groups.size());
        for (int index = 0; index < groups.size(); index++) {
            String name = index < declared.size() && !declared.get(index).name().isEmpty()
                    ? declared.get(index).name() : "arg" + index;
            String type = index < declared.size() ? declared.get(index).type() : "";
            int group = groups.get(index);
            ParameterTypeSchema parameter = parameterTypeForRegexp(sources.get(group), parameterTypes);
            List<Integer> valueGroups = parameter == null || parameter.valueGroup() == 0
                    ? List.of()
                    : List.of(group + parameter.valueGroup());
            captures.add(new Capture(name, type, parameter == null ? "" : parameter.placeholder(),
                    parameter == null ? "" : parameter.escape(), group, valueGroups, parameter, null));
        }
        return List.copyOf(captures);
    }

    private static @Nullable ParameterTypeSchema parameterTypeForRegexp(
            @Nullable String groupSource, List<ParameterTypeSchema> parameterTypes) {
        if (groupSource == null) {
            return null;
        }
        for (ParameterTypeSchema parameterType : parameterTypes) {
            if (parameterType.regexps().contains(groupSource)) {
                return parameterType;
            }
        }
        return null;
    }

    private static CompiledStep compileExpression(StepType stepType, Notation notation) {
        String expr = stepType.pattern();
        StringBuilder regex = new StringBuilder(expr.length() * 2);
        StringBuilder plain = new StringBuilder(expr.length() * 2);
        StringBuilder loose = new StringBuilder(expr.length() * 2);
        int literal = 0;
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
                appendRegexEscaped(plain, expr.charAt(i));
                appendRegexEscaped(loose, expr.charAt(i));
                if (Character.isLetterOrDigit(expr.charAt(i))) {
                    literal++;
                }
                i++;
                continue;
            }
            int group = ++groups;
            List<Integer> valueGroups = new ArrayList<>();
            StringBuilder accepts = new StringBuilder("(?:<[^>\r\n]+>|").append(VALUE_SPAN_MARKER);
            regex.append("((?:<[^>\r\n]+>|").append(VALUE_SPAN_MARKER);
            plain.append("((?:").append(VALUE_SPAN_MARKER);
            loose.append("(.+?)");
            for (int a = 0; a < parameter.regexps().size(); a++) {
                String alternative = parameter.regexps().get(a);
                StringBuilder converted = new StringBuilder(alternative.length() + 8);
                Regexps.appendKeepingOneGroup(converted, alternative, parameter.valueGroup());
                if (parameter.valueGroup() > 0) {
                    valueGroups.add(++groups);
                }
                regex.append("|(?:").append(converted).append(')');
                plain.append("|(?:").append(converted).append(')');
                accepts.append("|(?:").append(converted).append(')');
            }
            regex.append("))");
            plain.append("))");
            accepts.append(')');
            int index = captures.size();
            Pattern accepted;
            try {
                accepted = Pattern.compile(accepts.toString());
            } catch (PatternSyntaxException e) {
                accepted = null;
            }
            captures.add(new Capture(resolveParamName(stepType, index, parameter.placeholder()),
                    resolveParamType(stepType, index, parameter.type()), parameter.placeholder(), parameter.escape(),
                    group, List.copyOf(valueGroups), parameter, accepted));
            i += parameter.placeholder().length();
        }
        try {
            Pattern loosePattern = captures.isEmpty() || literal < NEAR_MISS_LITERAL ? null
                    : Pattern.compile(loose.toString());
            return new CompiledStep(stepType, Pattern.compile(regex.toString()), Pattern.compile(plain.toString()),
                    loosePattern, List.copyOf(captures), null);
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

    private static void appendRegexEscaped(StringBuilder out, char c) {
        switch (c) {
            case '.', '*', '+', '?', '^', '$', '|', '(', ')', '[', ']', '{', '}', '\\' -> out.append('\\').append(c);
            default -> out.append(c);
        }
    }

    private static String resolveParamName(StepType stepType, int index, String placeholder) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).name().isEmpty()) {
            return declared.get(index).name();
        }
        return placeholder;
    }

    private static String resolveParamType(StepType stepType, int index, String parameterType) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).type().isEmpty()) {
            return declared.get(index).type();
        }
        return parameterType;
    }
}

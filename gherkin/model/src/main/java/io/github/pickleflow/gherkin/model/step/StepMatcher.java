package io.github.pickleflow.gherkin.model.step;

import io.github.pickleflow.gherkin.model.StepKeyword;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
     * {@code prefix} and {@code suffix} are the literal text a step expression starts and ends with, which every text
     * its patterns match starts and ends with: checked before them, they rule out most definitions without running a
     * pattern. Both are empty for a regular expression.
     *
     * <p>{@code outline} and {@code loose} are compiled lazily on first use so compilations and runs that never touch
     * outline templates or near misses skip those {@link Pattern#compile(String)} calls.</p>
     */
    private static final class CompiledStep {

        private final StepType stepType;
        private final @Nullable Pattern plain;
        private final @Nullable String outlineSource;
        private final @Nullable String looseSource;
        private final List<Capture> captures;
        private final @Nullable String problem;
        private final String prefix;
        private final String suffix;
        private volatile @Nullable Pattern outline;
        private volatile boolean outlineCompiled;
        private volatile @Nullable Pattern loose;
        private volatile boolean looseCompiled;

        CompiledStep(StepType stepType, @Nullable Pattern plain, @Nullable String outlineSource,
                     @Nullable String looseSource, List<Capture> captures, @Nullable String problem,
                     String prefix, String suffix) {
            this.stepType = stepType;
            this.plain = plain;
            this.outlineSource = outlineSource;
            this.looseSource = looseSource;
            this.captures = captures;
            this.problem = problem;
            this.prefix = prefix;
            this.suffix = suffix;
        }

        static CompiledStep regex(StepType stepType, Pattern pattern, List<Capture> captures) {
            CompiledStep step = new CompiledStep(stepType, pattern, null, null, captures, null, "", "");
            step.outline = pattern;
            step.outlineCompiled = true;
            step.looseCompiled = true;
            return step;
        }

        static CompiledStep invalid(StepType stepType, String problem) {
            CompiledStep step = new CompiledStep(stepType, null, null, null, List.of(), problem, "", "");
            step.outlineCompiled = true;
            step.looseCompiled = true;
            return step;
        }

        StepType stepType() {
            return stepType;
        }

        @Nullable Pattern plain() {
            return plain;
        }

        @Nullable Pattern outline() {
            if (!outlineCompiled) {
                outline = compileLazy(outlineSource);
                outlineCompiled = true;
            }
            return outline;
        }

        @Nullable Pattern loose() {
            if (!looseCompiled) {
                loose = compileLazy(looseSource);
                looseCompiled = true;
            }
            return loose;
        }

        List<Capture> captures() {
            return captures;
        }

        @Nullable String problem() {
            return problem;
        }

        String prefix() {
            return prefix;
        }

        /** Whether {@code text} has the literal text this step's patterns start and end with: they cannot match else. */
        boolean mayMatch(String text) {
            return text.length() >= prefix.length() + suffix.length()
                    && text.startsWith(prefix) && text.endsWith(suffix);
        }

        private static @Nullable Pattern compileLazy(@Nullable String source) {
            if (source == null) {
                return null;
            }
            try {
                return Pattern.compile(source);
            } catch (PatternSyntaxException e) {
                return null;
            }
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
     * Pre-indexed parameter types and placeholder frames for compiling multiple step definitions against the same set
     * of parameter types without re-sorting or linearly scanning every placeholder at every character.
     *
     * <p>Immutable and safe to share across threads.</p>
     *
     * @since 0.1.0
     */
    public static final class Notation {

        private static final ParameterTypeSchema[] NO_TYPES = new ParameterTypeSchema[0];
        private static final Frame[] NO_FRAMES = new Frame[0];
        private static final int ASCII = 128;

        private final List<ParameterTypeSchema> types;
        private final ParameterTypeSchema[] @Nullable [] asciiTypes;
        private final Map<Character, ParameterTypeSchema[]> nonAsciiTypes;
        private final Frame[] @Nullable [] asciiOpenFrames;
        private final Map<Character, Frame[]> nonAsciiOpenFrames;
        private final Frame[] @Nullable [] asciiClosedFrames;
        private final Map<Character, Frame[]> nonAsciiClosedFrames;
        private final Map<ParameterTypeSchema, Optional<Pattern>> acceptsCache = new ConcurrentHashMap<>();

        private Notation(List<ParameterTypeSchema> types, List<Frame> frames) {
            this.types = types;
            Map<Character, List<ParameterTypeSchema>> typeBuckets = new HashMap<>();
            for (ParameterTypeSchema parameterType : types) {
                String placeholder = parameterType.placeholder();
                if (!placeholder.isEmpty()) {
                    typeBuckets.computeIfAbsent(placeholder.charAt(0), c -> new ArrayList<>()).add(parameterType);
                }
            }
            this.asciiTypes = new ParameterTypeSchema[ASCII][];
            this.nonAsciiTypes = new HashMap<>();
            typeBuckets.forEach((first, bucket) -> {
                ParameterTypeSchema[] array = bucket.toArray(NO_TYPES);
                if (first < ASCII) {
                    asciiTypes[first] = array;
                } else {
                    nonAsciiTypes.put(first, array);
                }
            });

            Map<Character, List<Frame>> openBuckets = new HashMap<>();
            Map<Character, List<Frame>> closedBuckets = new HashMap<>();
            for (Frame frame : frames) {
                char first = frame.prefix().charAt(0);
                Map<Character, List<Frame>> target = frame.suffix().isEmpty() ? openBuckets : closedBuckets;
                target.computeIfAbsent(first, c -> new ArrayList<>()).add(frame);
            }
            this.asciiOpenFrames = new Frame[ASCII][];
            this.nonAsciiOpenFrames = new HashMap<>();
            openBuckets.forEach((first, bucket) -> {
                Frame[] array = bucket.toArray(NO_FRAMES);
                if (first < ASCII) {
                    asciiOpenFrames[first] = array;
                } else {
                    nonAsciiOpenFrames.put(first, array);
                }
            });
            this.asciiClosedFrames = new Frame[ASCII][];
            this.nonAsciiClosedFrames = new HashMap<>();
            closedBuckets.forEach((first, bucket) -> {
                Frame[] array = bucket.toArray(NO_FRAMES);
                if (first < ASCII) {
                    asciiClosedFrames[first] = array;
                } else {
                    nonAsciiClosedFrames.put(first, array);
                }
            });
        }

        /**
         * Returns the parameter type each capture of {@code stepType}'s pattern takes, in order, reusing this
         * notation's index and skipping compilation of unused matching patterns.
         *
         * @param stepType step definition to inspect
         * @return the placeholder, or {@code ""}, of each capture, in order
         * @throws IllegalArgumentException with the reason when the pattern cannot be compiled
         */
        public List<String> captures(StepType stepType) {
            Objects.requireNonNull(stepType, "stepType");
            CompiledStep step = compile(stepType, this, true);
            if (step.problem() != null) {
                throw new IllegalArgumentException(step.problem());
            }
            return step.captures().stream().map(Capture::parameterType).toList();
        }

        List<ParameterTypeSchema> types() {
            return types;
        }

        ParameterTypeSchema @Nullable [] typesStartingWith(char first) {
            return first < ASCII ? asciiTypes[first] : nonAsciiTypes.get(first);
        }

        private Frame @Nullable [] openFramesStartingWith(char first) {
            return first < ASCII ? asciiOpenFrames[first] : nonAsciiOpenFrames.get(first);
        }

        private Frame @Nullable [] closedFramesStartingWith(char first) {
            return first < ASCII ? asciiClosedFrames[first] : nonAsciiClosedFrames.get(first);
        }

        @Nullable Pattern accepts(ParameterTypeSchema parameter) {
            Optional<Pattern> cached = acceptsCache.get(parameter);
            if (cached != null) {
                return cached.orElse(null);
            }
            StringBuilder accepts = new StringBuilder("(?:<[^>\r\n]+>");
            for (String alternative : parameter.regexps()) {
                StringBuilder converted = new StringBuilder(alternative.length() + 8);
                Regexps.appendKeepingOneGroup(converted, alternative, parameter.valueGroup());
                accepts.append("|(?:").append(converted).append(')');
            }
            accepts.append(')');
            Pattern compiled;
            try {
                compiled = Pattern.compile(accepts.toString());
            } catch (PatternSyntaxException e) {
                compiled = null;
            }
            acceptsCache.put(parameter, Optional.ofNullable(compiled));
            return compiled;
        }
    }

    /** What a placeholder writes before and after the name in it. */
    private record Frame(String prefix, String suffix) {
    }

    /** How many characters matching one step against one definition may read. */
    public static final int MATCH_BUDGET = 1_000_000;

    private static final StepMatcher EMPTY = new StepMatcher(List.of());

    private final List<CompiledStep> compiled;
    private final Map<StepType, CompiledStep> byStep;
    /** The definitions by the literal text they start with, to find those a text may match without trying them all. */
    private final Prefixes prefixes;

    private StepMatcher(List<CompiledStep> compiled) {
        this.compiled = compiled;
        Map<StepType, CompiledStep> byStep = new HashMap<>(compiled.size() * 2);
        for (CompiledStep step : compiled) {
            byStep.putIfAbsent(step.stepType(), step);
        }
        this.byStep = Map.copyOf(byStep);
        this.prefixes = Prefixes.of(compiled);
    }

    /**
     * A trie of the definitions' literal prefixes, each node holding, by their place in declaration order, the
     * definitions whose prefix ends there: walking a text down it passes every definition whose prefix the text starts
     * with, and no other. Built once with the matcher and only read after, so it is safe to share across threads.
     */
    private static final class Prefixes {

        private final Map<Character, Prefixes> next = new HashMap<>();
        private int[] ending = new int[0];

        static Prefixes of(List<CompiledStep> compiled) {
            Prefixes root = new Prefixes();
            Map<Prefixes, List<Integer>> endings = new HashMap<>();
            for (int index = 0; index < compiled.size(); index++) {
                String prefix = compiled.get(index).prefix();
                Prefixes node = root;
                for (int i = 0; i < prefix.length(); i++) {
                    node = node.next.computeIfAbsent(prefix.charAt(i), c -> new Prefixes());
                }
                endings.computeIfAbsent(node, n -> new ArrayList<>()).add(index);
            }
            endings.forEach((node, indices) -> {
                int[] array = new int[indices.size()];
                for (int i = 0; i < array.length; i++) {
                    array[i] = indices.get(i);
                }
                node.ending = array;
            });
            return root;
        }

        /** The places, in declaration order, of the definitions whose prefix {@code text} starts with. */
        int[] candidates(String text) {
            int[] found = ending;
            int count = found.length;
            boolean own = false; // whether found is this call's array, not the root's
            Prefixes node = this;
            for (int i = 0; i < text.length() && node != null; i++) {
                node = node.next.get(text.charAt(i));
                if (node != null && node.ending.length > 0) {
                    if (!own || count + node.ending.length > found.length) {
                        found = Arrays.copyOf(found, Math.max(count + node.ending.length, found.length * 2));
                        own = true;
                    }
                    System.arraycopy(node.ending, 0, found, count, node.ending.length);
                    count += node.ending.length;
                }
            }
            if (!own) {
                return found; // the root's: only definitions with no prefix, in order already
            }
            int[] sorted = Arrays.copyOf(found, count);
            Arrays.sort(sorted);
            return sorted;
        }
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
     * Compiles {@code stepTypes}, whose step expressions may use the placeholders of {@code parameterTypes}. A
     * definition that cannot compile never matches; {@link #invalidSteps()} says why.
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
            compiled.add(compile(Objects.requireNonNull(stepType, "stepType"), notation, false));
        }
        return new StepMatcher(List.copyOf(compiled));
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
        return notation(Objects.requireNonNull(parameterTypes, "parameterTypes")).captures(stepType);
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
        for (int index : prefixes.candidates(stepText)) {
            CompiledStep step = compiled.get(index);
            Pattern pattern = inOutline ? step.outline() : step.plain();
            if (pattern == null || !step.stepType().kind().matches(effectiveKeyword) || !step.mayMatch(stepText)) {
                continue;
            }
            Matcher matcher = pattern.matcher(new BudgetedText(stepText));
            try {
                if (!matcher.matches()) {
                    continue;
                }
            } catch (OverBudget e) {
                continue;
            }
            matches.add(new Match(step.stepType(), arguments(step, matcher, stepTextOffset),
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
     * parameters, which would nearly match most steps. Outline placeholders are accepted.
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
        for (int index : prefixes.candidates(stepText)) {
            CompiledStep step = compiled.get(index);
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
        CompiledStep step = byStep.get(stepType);
        return step == null ? List.of() : rejected(step, stepText, stepTextOffset);
    }

    private List<Rejected> rejected(CompiledStep step, String stepText, int stepTextOffset) {
        Pattern loose = step.loose();
        if (loose == null || !step.mayMatch(stepText)) {
            return List.of();
        }
        Matcher matcher = loose.matcher(new BudgetedText(stepText));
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
            rejected.add(new Rejected(capture.name(), parameter, stepText.substring(start, end),
                    new Span(stepTextOffset + start, stepTextOffset + end)));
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

    private static List<Argument> arguments(CompiledStep step, Matcher matcher, int stepTextOffset) {
        List<Argument> arguments = new ArrayList<>(step.captures().size());
        for (Capture capture : step.captures()) {
            int start = matcher.start(capture.group());
            if (start < 0) {
                arguments.add(new Argument(capture.name(), capture.type(), capture.escape(), null, null));
                continue;
            }
            int end = matcher.end(capture.group());
            Span text = new Span(stepTextOffset + start, stepTextOffset + end);
            Span value = text;
            for (int group : capture.valueGroups()) {
                int vStart = matcher.start(group);
                if (vStart >= 0) {
                    int vEnd = matcher.end(group);
                    value = new Span(stepTextOffset + vStart, stepTextOffset + vEnd);
                    break;
                }
            }
            arguments.add(new Argument(capture.name(), capture.type(), capture.escape(), text, value));
        }
        return arguments;
    }

    /**
     * Compiles and indexes {@code parameterTypes} for reuse across multiple {@link Notation#captures(StepType)} calls.
     *
     * @param parameterTypes every parameter type step expressions may use; none are built in
     * @return an immutable, pre-indexed notation
     * @throws IllegalArgumentException if two parameter types share a placeholder
     * @since 0.1.0
     */
    public static Notation notation(List<ParameterTypeSchema> parameterTypes) {
        Objects.requireNonNull(parameterTypes, "parameterTypes");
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

    private static CompiledStep compile(StepType stepType, Notation notation, boolean capturesOnly) {
        if (stepType.patternKind() == StepType.PatternKind.REGEX) {
            try {
                Pattern pattern = Pattern.compile(stepType.pattern());
                List<Integer> groups = Regexps.outermostGroups(stepType.pattern(), pattern.matcher("").groupCount());
                List<Capture> captures = regexCaptures(groups, stepType.parameters(), stepType.pattern(),
                        notation.types());
                return CompiledStep.regex(stepType, pattern, captures);
            } catch (PatternSyntaxException e) {
                return CompiledStep.invalid(stepType, "Invalid regular expression '" + stepType.pattern() + "': "
                        + e.getDescription());
            }
        }
        return compileExpression(stepType, notation, capturesOnly);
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

    private static CompiledStep compileExpression(StepType stepType, Notation notation, boolean capturesOnly) {
        String expr = stepType.pattern();
        StringBuilder regex = capturesOnly ? null : new StringBuilder(expr.length() * 2);
        StringBuilder plain = new StringBuilder(expr.length() * 2);
        StringBuilder loose = capturesOnly ? null : new StringBuilder(expr.length() * 2);
        int literal = 0;
        // the literal text before the first placeholder, and since the last one
        StringBuilder prefix = new StringBuilder();
        StringBuilder suffix = new StringBuilder();
        List<Capture> captures = new ArrayList<>();
        int groups = 0;
        int i = 0;
        while (i < expr.length()) {
            char first = expr.charAt(i);
            ParameterTypeSchema parameter = placeholderAt(expr, i, notation.typesStartingWith(first));
            String openName = openNameAt(expr, i, notation.openFramesStartingWith(first));
            if (openName != null && (parameter == null || openName.length() > parameter.placeholder().length())) {
                return CompiledStep.invalid(stepType,
                        "Unknown parameter type '" + openName + "' in step expression '" + expr + "'");
            }
            if (parameter == null) {
                String unknown = closedNameAt(expr, i, notation.closedFramesStartingWith(first));
                if (unknown != null) {
                    return CompiledStep.invalid(stepType,
                            "Unknown parameter type '" + unknown + "' in step expression '" + expr + "'");
                }
                if (regex != null) {
                    appendRegexEscaped(regex, first);
                }
                appendRegexEscaped(plain, first);
                if (loose != null) {
                    appendRegexEscaped(loose, first);
                }
                if (Character.isLetterOrDigit(first)) {
                    literal++;
                }
                (captures.isEmpty() ? prefix : suffix).append(first);
                i++;
                continue;
            }
            suffix.setLength(0);
            int group = ++groups;
            List<Integer> valueGroups = new ArrayList<>();
            if (regex != null) {
                regex.append("((?:<[^>\r\n]+>");
            }
            plain.append("((?:");
            if (loose != null) {
                loose.append("(.+?)");
            }
            for (int a = 0; a < parameter.regexps().size(); a++) {
                String alternative = parameter.regexps().get(a);
                StringBuilder converted = new StringBuilder(alternative.length() + 8);
                Regexps.appendKeepingOneGroup(converted, alternative, parameter.valueGroup());
                if (parameter.valueGroup() > 0) {
                    valueGroups.add(++groups);
                }
                if (regex != null) {
                    regex.append("|(?:").append(converted).append(')');
                }
                plain.append(a == 0 ? "(?:" : "|(?:").append(converted).append(')');
            }
            if (regex != null) {
                regex.append("))");
            }
            plain.append("))");
            int index = captures.size();
            Pattern accepted = capturesOnly ? null : notation.accepts(parameter);
            captures.add(new Capture(resolveParamName(stepType, index, parameter.placeholder()),
                    resolveParamType(stepType, index, parameter.type()), parameter.placeholder(), parameter.escape(),
                    group, List.copyOf(valueGroups), parameter, accepted));
            i += parameter.placeholder().length();
        }
        try {
            Pattern plainPattern = Pattern.compile(plain.toString());
            String outlineSource = regex == null ? null : regex.toString();
            String looseSource = loose == null || captures.isEmpty() || literal < NEAR_MISS_LITERAL
                    ? null : loose.toString();
            // with no placeholder, the whole text is the prefix: the suffix would repeat it
            return new CompiledStep(stepType, plainPattern, outlineSource, looseSource, List.copyOf(captures), null,
                    prefix.toString(), suffix.toString());
        } catch (PatternSyntaxException e) {
            return CompiledStep.invalid(stepType, "Invalid step expression '" + expr + "': " + e.getDescription());
        }
    }

    /** The parameter type whose placeholder starts at {@code at}, the longest if several do, or {@code null}. */
    private static @Nullable ParameterTypeSchema placeholderAt(String expr, int at,
                                                               ParameterTypeSchema @Nullable [] candidates) {
        if (candidates == null) {
            return null;
        }
        for (ParameterTypeSchema parameter : candidates) {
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
    private static @Nullable String openNameAt(String expr, int at, Frame @Nullable [] frames) {
        if (frames == null) {
            return null;
        }
        String longest = null;
        for (Frame frame : frames) {
            int start = at + frame.prefix().length();
            if (!expr.startsWith(frame.prefix(), at) || start >= expr.length()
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
    private static @Nullable String closedNameAt(String expr, int at, Frame @Nullable [] frames) {
        if (frames == null) {
            return null;
        }
        for (Frame frame : frames) {
            if (!expr.startsWith(frame.prefix(), at)) {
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

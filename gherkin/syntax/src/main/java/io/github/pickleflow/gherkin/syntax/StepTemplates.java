package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The text a step completion inserts: a step definition's pattern with a value for each parameter that its parameter
 * type accepts, each value a {@link Completions.TabStop}. A value is one the user already typed for it, an outline
 * {@code <column>} of the same name, the type's {@linkplain ParameterTypeSchema#example() example}, the first constant
 * of an enumeration, or a sample the type's regular expressions match ({@code 1} for {@code {int}}, {@code "name"}
 * for {@code {string}}, the parameter's name for {@code {word}}), read from the regular expression itself when no
 * stock sample fits ({@code AAA-1111} for {@code [A-Z]{3}-\d{4}}).
 */
final class StepTemplates {

    /** Sample values tried, in order, after the parameter's own name. */
    private static final List<String> SAMPLES = List.of("1", "1.5", "true", "value", "x");

    /** Delimiters tried around a sample, so quoted parameter types get a quoted value. */
    private static final List<String> QUOTES = List.of("", "\"", "'");

    private StepTemplates() {}

    /** A literal run of a step's text, or one of its parameters. */
    private sealed interface Segment permits Literal, Parameter {}

    private record Literal(String text) implements Segment {}

    /**
     * A parameter: its name, the regular expressions its text matches as alternatives, and the group of the matching
     * alternative that holds the value, 0 for all of it.
     */
    private record Parameter(String name, List<String> regexps, int valueGroup, String example) implements Segment {

        Parameter(String name, List<String> regexps, int valueGroup) {
            this(name, regexps, valueGroup, "");
        }
    }

    /** A step definition read as segments, and the pattern its whole text matches, group per parameter. */
    record Shape(List<Segment> segments, Pattern pattern, List<Integer> groups) {

        /**
         * Whether {@code typed} is the start of a text this step matches, ignoring case.
         */
        @SuppressWarnings("JdkObsolete") // hitEnd is what tells a partial match: more input could still match
        boolean startsWith(String typed) {
            Matcher matcher = pattern.matcher(typed);
            return matcher.matches() || matcher.hitEnd();
        }
    }

    /** What a completion inserts and where its tab stops are. */
    record Insertion(String text, List<Completions.TabStop> tabStops) {}

    /**
     * Reads {@code stepType} as segments, or {@code null} when its pattern is a regular expression this cannot turn
     * into text that matches it (backreferences or Unicode classes outside groups, say).
     */
    static @Nullable Shape shape(StepType stepType, List<ParameterTypeSchema> parameterTypes) {
        List<Segment> segments = stepType.patternKind() == StepType.PatternKind.EXPRESSION
                ? expressionSegments(stepType, parameterTypes)
                : regexSegments(stepType);
        if (segments == null) {
            return null;
        }
        StringBuilder regex = new StringBuilder();
        List<Integer> groups = new ArrayList<>();
        int group = 0;
        try {
            for (Segment segment : segments) {
                if (segment instanceof Literal literal) {
                    regex.append(Pattern.quote(literal.text()));
                    continue;
                }
                Parameter parameter = (Parameter) segment;
                groups.add(++group);
                regex.append("(<[^>\\r\\n]+>");
                for (String alternative : parameter.regexps()) {
                    group += Pattern.compile(alternative).matcher("").groupCount();
                    regex.append("|(?:").append(alternative).append(')');
                }
                regex.append(')');
            }
            return new Shape(List.copyOf(segments),
                    Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE),
                    List.copyOf(groups));
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    /**
     * The text to insert for {@code shape}, keeping the values of the parameters {@code typed} already holds.
     *
     * @param shape          the step's shape
     * @param typed          what the user typed of the step so far
     * @param outlineColumns the Examples columns of the outline the step is in, or none
     */
    static Insertion insertion(Shape shape, String typed, List<String> outlineColumns) {
        List<String> typedValues = typedValues(shape, typed);
        List<String> columnChoices = outlineColumns.stream().map(column -> "<" + column + ">").toList();
        StringBuilder text = new StringBuilder();
        List<Completions.TabStop> stops = new ArrayList<>();
        int index = 0;
        for (Segment segment : shape.segments()) {
            if (segment instanceof Literal literal) {
                text.append(literal.text());
                continue;
            }
            Parameter parameter = (Parameter) segment;
            String typedValue = index < typedValues.size() ? typedValues.get(index) : null;
            index++;
            Value value = typedValue != null
                    ? new Value(typedValue, 0, typedValue.length(), List.of())
                    : value(parameter, outlineColumns);
            List<String> choices = new ArrayList<>(value.choices());
            for (String column : columnChoices) {
                if (!choices.contains(column)) {
                    choices.add(column);
                }
            }
            if (!choices.isEmpty()) {
                String current = value.text().substring(value.start(), value.end());
                if (!choices.contains(current)) {
                    choices.add(0, current);
                }
            }
            int at = text.length();
            text.append(value.text());
            stops.add(new Completions.TabStop(at + value.start(), at + value.end(), parameter.name(), choices));
        }
        return new Insertion(text.toString(), List.copyOf(stops));
    }

    /**
     * The values {@code typed} holds for its leading parameters: those it wrote up to the text after them, or to its
     * end when what follows the last of them begins that text.
     */
    private static List<String> typedValues(Shape shape, String typed) {
        List<Segment> segments = shape.segments();
        for (int count = shape.groups().size(); count > 0; count--) {
            StringBuilder regex = new StringBuilder();
            String after = "";
            int seen = 0;
            for (int s = 0; s < segments.size(); s++) {
                Segment segment = segments.get(s);
                if (segment instanceof Literal literal) {
                    regex.append(Pattern.quote(literal.text()));
                    continue;
                }
                Parameter parameter = (Parameter) segment;
                regex.append("(<[^>\\r\\n]+>");
                for (String alternative : parameter.regexps()) {
                    regex.append("|(?:").append(alternative).append(')');
                }
                regex.append(')');
                if (++seen == count) {
                    after = s + 1 < segments.size() && segments.get(s + 1) instanceof Literal literal
                            ? literal.text() : "";
                    break;
                }
            }
            int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
            Matcher matcher = Pattern.compile(regex + Pattern.quote(after), flags).matcher(typed);
            if (after.isEmpty() || !matcher.lookingAt()) {
                matcher = Pattern.compile(regex.toString(), flags).matcher(typed);
                if (!matcher.lookingAt() || !after.toLowerCase(Locale.ROOT)
                        .startsWith(typed.substring(matcher.end()).toLowerCase(Locale.ROOT))) {
                    continue;
                }
            }
            List<String> values = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                values.add(matcher.group(shape.groups().get(i)));
            }
            return values;
        }
        return List.of();
    }

    /** A value for a parameter, the part of it a tab stop selects, and other values to offer. */
    private record Value(String text, int start, int end, List<String> choices) {}

    private static Value value(Parameter parameter, List<String> outlineColumns) {
        for (String column : outlineColumns) {
            if (column.equalsIgnoreCase(parameter.name())) {
                String text = "<" + column + ">";
                return new Value(text, 0, text.length(), List.of());
            }
        }
        if (!parameter.example().isEmpty()) {
            Value example = valueIn(parameter, parameter.example());
            if (example != null) {
                return example;
            }
        }
        List<String> constants = constants(parameter.regexps());
        if (constants != null) {
            return new Value(constants.get(0), 0, constants.get(0).length(), constants);
        }
        List<String> candidates = new ArrayList<>(SAMPLES.size() + 1);
        if (!parameter.name().isEmpty()) {
            candidates.add(parameter.name());
        }
        candidates.addAll(SAMPLES);
        for (String candidate : candidates) {
            for (String quote : QUOTES) {
                String text = quote + candidate + quote;
                for (String alternative : parameter.regexps()) {
                    Matcher matcher = Pattern.compile(alternative).matcher(text);
                    if (!matcher.matches()) {
                        continue;
                    }
                    int group = parameter.valueGroup();
                    if (group > 0 && group <= matcher.groupCount() && matcher.start(group) >= 0) {
                        return new Value(text, matcher.start(group), matcher.end(group), List.of());
                    }
                    return new Value(text, 0, text.length(), List.of());
                }
            }
        }
        for (String alternative : parameter.regexps()) {
            String generated = generated(alternative);
            if (generated == null) {
                continue;
            }
            Matcher matcher = Pattern.compile(alternative).matcher(generated);
            int group = parameter.valueGroup();
            if (matcher.matches() && group > 0 && group <= matcher.groupCount() && matcher.start(group) >= 0) {
                return new Value(generated, matcher.start(group), matcher.end(group), List.of());
            }
            return new Value(generated, 0, generated.length(), List.of());
        }
        String fallback = parameter.name().isEmpty() ? "value" : parameter.name();
        return new Value(fallback, 0, fallback.length(), List.of());
    }

    /**
     * A text {@code parameterType} accepts, such as {@code AAA-1111} for {@code [A-Z]{3}-\d{4}}, for telling the user
     * what a value should look like; {@code null} when none is found.
     *
     * @param parameterType the parameter type
     * @return a sample value, written as a step writes it (quoted, for a quoted type)
     */
    static @Nullable String sample(ParameterTypeSchema parameterType) {
        Value value = value(new Parameter("", parameterType.regexps(), parameterType.valueGroup(),
                parameterType.example()), List.of());
        for (String alternative : parameterType.regexps()) {
            if (Pattern.compile(alternative).matcher(value.text()).matches()) {
                return value.text();
            }
        }
        return null;
    }

    /** {@code text} as a value of {@code parameter}, its value group selected, or {@code null} when it does not match. */
    private static @Nullable Value valueIn(Parameter parameter, String text) {
        for (String alternative : parameter.regexps()) {
            Matcher matcher = Pattern.compile(alternative).matcher(text);
            if (!matcher.matches()) {
                continue;
            }
            int group = parameter.valueGroup();
            if (group > 0 && group <= matcher.groupCount() && matcher.start(group) >= 0) {
                return new Value(text, matcher.start(group), matcher.end(group), List.of());
            }
            return new Value(text, 0, text.length(), List.of());
        }
        return null;
    }

    /** A text {@code regexp} matches, read from it as a regular expression step's text is, or {@code null}. */
    private static @Nullable String generated(String regexp) {
        try {
            StringBuilder text = new StringBuilder();
            for (Segment segment : new RegexReader(regexp, List.of()).read(0, regexp.length())) {
                text.append(segment instanceof Literal literal ? literal.text()
                        : value((Parameter) segment, List.of()).text());
            }
            return Pattern.compile(regexp).matcher(text).matches() ? text.toString() : null;
        } catch (IllegalArgumentException unreadable) {
            return null;
        }
    }

    /**
     * The constants a parameter type matches when its regular expressions are only literal alternatives, such as
     * {@code red} and {@code green|blue}, or null.
     */
    private static @Nullable List<String> constants(List<String> regexps) {
        List<String> constants = new ArrayList<>();
        for (String regexp : regexps) {
            String body = regexp.startsWith("(?:") && regexp.endsWith(")")
                    ? regexp.substring(3, regexp.length() - 1) : regexp;
            for (String piece : body.split("\\|", -1)) {
                String literal = unescapeLiteral(piece);
                if (literal == null || literal.isEmpty()) {
                    return null;
                }
                if (!constants.contains(literal)) {
                    constants.add(literal);
                }
            }
        }
        return constants.isEmpty() ? null : List.copyOf(constants);
    }

    /** {@code text} as the literal it matches when it has no regular expression operators, or null. */
    private static @Nullable String unescapeLiteral(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                if (i + 1 >= text.length() || Character.isLetterOrDigit(text.charAt(i + 1))) {
                    return null;
                }
                out.append(text.charAt(++i));
            } else if (".*+?^$|()[]{}".indexOf(c) >= 0) {
                return null;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    // --------------------------------------------------------------------------------------------
    // Step expressions
    // --------------------------------------------------------------------------------------------

    private static List<Segment> expressionSegments(StepType stepType, List<ParameterTypeSchema> parameterTypes) {
        List<ParameterTypeSchema> longestFirst = new ArrayList<>(parameterTypes);
        longestFirst.sort(Comparator.comparingInt((ParameterTypeSchema type) -> type.placeholder().length())
                .reversed());
        String pattern = stepType.pattern();
        List<Segment> segments = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int index = 0;
        int i = 0;
        while (i < pattern.length()) {
            ParameterTypeSchema type = null;
            for (ParameterTypeSchema candidate : longestFirst) {
                if (pattern.startsWith(candidate.placeholder(), i)) {
                    type = candidate;
                    break;
                }
            }
            if (type == null) {
                literal.append(pattern.charAt(i++));
                continue;
            }
            if (!literal.isEmpty()) {
                segments.add(new Literal(literal.toString()));
                literal.setLength(0);
            }
            segments.add(new Parameter(parameterName(stepType, index++, type.placeholder()), type.regexps(),
                    type.valueGroup(), type.example()));
            i += type.placeholder().length();
        }
        if (!literal.isEmpty()) {
            segments.add(new Literal(literal.toString()));
        }
        return segments;
    }

    private static String parameterName(StepType stepType, int index, String placeholder) {
        List<StepType.Parameter> declared = stepType.parameters();
        if (index < declared.size() && !declared.get(index).name().isEmpty()) {
            return declared.get(index).name();
        }
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < placeholder.length(); i++) {
            char c = placeholder.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_') {
                name.append(c);
            }
        }
        return name.isEmpty() ? "value" : name.toString().toLowerCase(Locale.ROOT);
    }

    // --------------------------------------------------------------------------------------------
    // Regular expressions
    // --------------------------------------------------------------------------------------------

    /** Characters tried, in order, for a character class or other single-character atom. */
    private static final String SAMPLE_CHARACTERS = "a1 A-_.x";

    /**
     * The segments of a regular expression step: a parameter per capturing group, and between them text the
     * expression matches: literal characters as written ({@code items?} reads {@code items}), a matching character
     * for {@code \d}, {@code \w}, {@code \s}, {@code .} or a character class, as many as a quantifier needs, the
     * first alternative of an alternation, and nothing for anchors, lookarounds and optional groups. Null when the
     * expression holds something this cannot read, or its text does not match it after all.
     */
    private static @Nullable List<Segment> regexSegments(StepType stepType) {
        String pattern = stepType.pattern();
        RegexReader reader = new RegexReader(pattern, stepType.parameters());
        List<Segment> segments;
        try {
            segments = reader.read(0, pattern.length());
        } catch (IllegalArgumentException unreadable) {
            return null;
        }
        StringBuilder sample = new StringBuilder();
        for (Segment segment : segments) {
            sample.append(segment instanceof Literal literal ? literal.text()
                    : value((Parameter) segment, List.of()).text());
        }
        try {
            return Pattern.compile(pattern).matcher(sample).matches() ? merge(segments) : null;
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    /** Joins adjacent literals. */
    private static List<Segment> merge(List<Segment> segments) {
        List<Segment> merged = new ArrayList<>();
        for (Segment segment : segments) {
            if (segment instanceof Literal literal && !merged.isEmpty()
                    && merged.get(merged.size() - 1) instanceof Literal previous) {
                merged.set(merged.size() - 1, new Literal(previous.text() + literal.text()));
            } else if (!(segment instanceof Literal literal && literal.text().isEmpty())) {
                merged.add(segment);
            }
        }
        return List.copyOf(merged);
    }

    /** Reads a regular expression into segments, numbering its capturing groups as parameters. */
    private static final class RegexReader {

        private final String pattern;
        private final List<StepType.Parameter> declared;
        private int parameters;

        RegexReader(String pattern, List<StepType.Parameter> declared) {
            this.pattern = pattern;
            this.declared = declared;
        }

        /** The segments of {@code [from, to)}: its first alternative. Throws when unreadable. */
        List<Segment> read(int from, int to) {
            int end = firstAlternativeEnd(from, to);
            List<Segment> segments = new ArrayList<>();
            int i = from;
            while (i < end) {
                char c = pattern.charAt(i);
                if (c == '(') {
                    i = group(i, end, segments);
                    continue;
                }
                if (c == '^' || c == '$') {
                    i++;
                    continue;
                }
                String atom;
                int next;
                boolean plain = false;
                if (c == '\\') {
                    if (pattern.startsWith("\\Q", i)) {
                        int close = pattern.indexOf("\\E", i + 2);
                        int stop = close < 0 || close > end ? end : close;
                        segments.add(new Literal(pattern.substring(i + 2, stop)));
                        i = close < 0 || close > end ? end : close + 2;
                        continue;
                    }
                    if (i + 1 >= end) {
                        throw new IllegalArgumentException("dangling escape");
                    }
                    atom = escape(pattern.charAt(i + 1));
                    plain = !Character.isLetterOrDigit(pattern.charAt(i + 1));
                    next = i + 2;
                } else if (c == '[') {
                    int close = classEnd(i, end);
                    atom = sampleOf(pattern.substring(i, close));
                    next = close;
                } else if (c == '.') {
                    atom = ".";
                    next = i + 1;
                } else if ("*+?{|)".indexOf(c) >= 0) {
                    throw new IllegalArgumentException("quantifier without an atom");
                } else {
                    atom = String.valueOf(c);
                    plain = true;
                    next = i + 1;
                }
                Quantifier quantifier = quantifier(next, end);
                segments.add(new Literal(quantifier.repeat(atom, plain)));
                i = quantifier.end();
            }
            return segments;
        }

        /** Reads the group at {@code open}, adding what it stands for; returns the offset after it. */
        private int group(int open, int end, List<Segment> segments) {
            int close = groupEnd(open, end);
            Quantifier quantifier = quantifier(close + 1, end);
            String inner = pattern.substring(open + 1, close);
            boolean lookaround = inner.startsWith("?=") || inner.startsWith("?!") || inner.startsWith("?<=")
                    || inner.startsWith("?<!");
            boolean named = inner.startsWith("?<") && !lookaround;
            if (lookaround || (inner.startsWith("?") && !named && inner.indexOf(':') < 0 && !inner.startsWith("?>"))) {
                // a lookaround or an inline flag, such as (?i), matches no text
                return quantifier.end();
            }
            if (!inner.startsWith("?") || named) {
                int bodyStart = named ? open + 1 + inner.indexOf('>') + 1 : open + 1;
                String name = parameters < declared.size() && !declared.get(parameters).name().isEmpty()
                        ? declared.get(parameters).name()
                        : named ? pattern.substring(open + 3, bodyStart - 1) : "arg" + parameters;
                parameters++;
                segments.add(new Parameter(name, List.of(pattern.substring(bodyStart, close)), 0));
                return quantifier.end();
            }
            if (quantifier.min() == 0) {
                return quantifier.end();
            }
            int bodyStart = inner.startsWith("?>") ? open + 3 : open + 1 + inner.indexOf(':') + 1;
            List<Segment> body = read(bodyStart, close);
            for (int n = 0; n < quantifier.min(); n++) {
                segments.addAll(body);
            }
            return quantifier.end();
        }

        private int firstAlternativeEnd(int from, int to) {
            int depth = 0;
            for (int i = from; i < to; i++) {
                char c = pattern.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == '[') {
                    i = classEnd(i, to) - 1;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                } else if (c == '|' && depth == 0) {
                    return i;
                }
            }
            return to;
        }

        /** The offset of the {@code )} closing the group opened at {@code open}. */
        private int groupEnd(int open, int to) {
            int depth = 0;
            for (int i = open; i < to; i++) {
                char c = pattern.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == '[') {
                    i = classEnd(i, to) - 1;
                } else if (c == '(') {
                    depth++;
                } else if (c == ')' && --depth == 0) {
                    return i;
                }
            }
            throw new IllegalArgumentException("unclosed group");
        }

        /** The offset after the character class opened at {@code open}. */
        private int classEnd(int open, int to) {
            int i = open + 1;
            if (i < to && pattern.charAt(i) == '^') {
                i++;
            }
            if (i < to && pattern.charAt(i) == ']') {
                i++;
            }
            int depth = 1;
            for (; i < to; i++) {
                char c = pattern.charAt(i);
                if (c == '\\') {
                    i++;
                } else if (c == '[') {
                    depth++;
                } else if (c == ']' && --depth == 0) {
                    return i + 1;
                }
            }
            throw new IllegalArgumentException("unclosed character class");
        }

        private Quantifier quantifier(int at, int to) {
            if (at >= to) {
                return new Quantifier(1, at);
            }
            char c = pattern.charAt(at);
            int min;
            int end;
            if (c == '?' || c == '*') {
                min = 0;
                end = at + 1;
            } else if (c == '+') {
                min = 1;
                end = at + 1;
            } else if (c == '{') {
                int close = pattern.indexOf('}', at);
                if (close < 0 || close >= to) {
                    throw new IllegalArgumentException("unclosed quantifier");
                }
                String bounds = pattern.substring(at + 1, close);
                int comma = bounds.indexOf(',');
                min = Integer.parseInt((comma < 0 ? bounds : bounds.substring(0, comma)).strip());
                end = close + 1;
            } else {
                return new Quantifier(1, at);
            }
            if (end < to && (pattern.charAt(end) == '?' || pattern.charAt(end) == '+')) {
                end++;
            }
            return new Quantifier(min, end);
        }
    }

    /**
     * How often an atom repeats in the text: {@code min} times, from offset {@code end} on. A plain character keeps
     * its place even when optional, as {@code items?} still reads {@code items}.
     */
    private record Quantifier(int min, int end) {

        String repeat(String atom, boolean plain) {
            return atom.repeat(plain ? Math.max(1, min) : min);
        }
    }

    /** A character an escape {@code \c} matches, or none for a boundary. Throws for one this cannot write. */
    private static String escape(char c) {
        return switch (c) {
            case 'd' -> "1";
            case 'D', 'w', 'S' -> "a";
            case 'W', 's', 'h' -> " ";
            case 't' -> "\t";
            case 'b', 'B', 'A', 'z', 'Z', 'G' -> "";
            default -> {
                if (Character.isLetterOrDigit(c)) {
                    throw new IllegalArgumentException("unsupported escape \\" + c);
                }
                yield String.valueOf(c);
            }
        };
    }

    /** A character the character class {@code characterClass} matches. Throws when none of those tried does. */
    private static String sampleOf(String characterClass) {
        Pattern pattern = Pattern.compile(characterClass);
        for (int i = 0; i < SAMPLE_CHARACTERS.length(); i++) {
            String candidate = String.valueOf(SAMPLE_CHARACTERS.charAt(i));
            if (pattern.matcher(candidate).matches()) {
                return candidate;
            }
        }
        String others = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ!\"#$%&'()*+,/:;<=>?@[\\]^`{|}~";
        for (int i = 0; i < others.length(); i++) {
            String candidate = String.valueOf(others.charAt(i));
            if (pattern.matcher(candidate).matches()) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("no sample for " + characterClass);
    }
}

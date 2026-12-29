package io.github.pickleflow.gherkin.model.step;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Compiles step definitions: a regular expression as it is, and a step expression into the patterns that match its
 * text, its text in an outline, and its near misses, with where each argument is in them.
 */
final class StepCompiler {

    /** How many letters and digits a step expression's literal text needs for its near misses to count. */
    static final int NEAR_MISS_LITERAL = 3;

    private StepCompiler() {}

    static CompiledStep compile(StepType stepType, StepMatcher.Notation notation, boolean capturesOnly) {
        if (stepType.patternKind() == StepType.PatternKind.REGEX) {
            try {
                Pattern pattern = Pattern.compile(stepType.pattern());
                List<Integer> groups = Regexps.outermostGroups(stepType.pattern(), pattern.matcher("").groupCount());
                List<CompiledStep.Capture> captures = regexCaptures(groups, stepType.parameters(), stepType.pattern(),
                        notation.types());
                return CompiledStep.regex(stepType, pattern, captures);
            } catch (PatternSyntaxException e) {
                return CompiledStep.invalid(stepType, "Invalid regular expression '" + stepType.pattern() + "': "
                        + e.getDescription());
            }
        }
        return compileExpression(stepType, notation, capturesOnly);
    }

    private static List<CompiledStep.Capture> regexCaptures(List<Integer> groups, List<StepType.Parameter> declared,
                                               String pattern, List<ParameterTypeSchema> parameterTypes) {
        Map<Integer, String> sources = Regexps.outermostGroupSources(pattern);
        List<CompiledStep.Capture> captures = new ArrayList<>(groups.size());
        for (int index = 0; index < groups.size(); index++) {
            String name = index < declared.size() && !declared.get(index).name().isEmpty()
                    ? declared.get(index).name() : "arg" + index;
            String type = index < declared.size() ? declared.get(index).type() : "";
            int group = groups.get(index);
            ParameterTypeSchema parameter = parameterTypeForRegexp(sources.get(group), parameterTypes);
            List<Integer> valueGroups = parameter == null || parameter.valueGroup() == 0
                    ? List.of()
                    : List.of(group + parameter.valueGroup());
            captures.add(new CompiledStep.Capture(name, type, parameter == null ? "" : parameter.placeholder(),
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

    private static CompiledStep compileExpression(StepType stepType, StepMatcher.Notation notation, boolean capturesOnly) {
        String expr = stepType.pattern();
        StringBuilder regex = capturesOnly ? null : new StringBuilder(expr.length() * 2);
        StringBuilder plain = new StringBuilder(expr.length() * 2);
        StringBuilder loose = capturesOnly ? null : new StringBuilder(expr.length() * 2);
        int literal = 0;
        // the literal text before the first placeholder, and since the last one
        StringBuilder prefix = new StringBuilder();
        StringBuilder suffix = new StringBuilder();
        List<CompiledStep.Capture> captures = new ArrayList<>();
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
            captures.add(new CompiledStep.Capture(resolveParamName(stepType, index, parameter.placeholder()),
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
    private static @Nullable String openNameAt(String expr, int at, PlaceholderFrame @Nullable [] frames) {
        if (frames == null) {
            return null;
        }
        String longest = null;
        for (PlaceholderFrame frame : frames) {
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
    private static @Nullable String closedNameAt(String expr, int at, PlaceholderFrame @Nullable [] frames) {
        if (frames == null) {
            return null;
        }
        for (PlaceholderFrame frame : frames) {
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

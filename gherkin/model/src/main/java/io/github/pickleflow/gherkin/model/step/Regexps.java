package io.github.pickleflow.gherkin.model.step;

import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading the regular expressions of step definitions and parameter types as {@link StepMatcher} combines them: which
 * of their groups are which, and what cannot stand inside another pattern.
 */
final class Regexps {

    private Regexps() {}

    /**
     * Why {@code regexp}, a valid regular expression, cannot stand inside a step pattern, or {@code null} when it can.
     * A backreference ({@code \1}, {@code \k<name>}) would name a group of the step pattern, not its own, comments
     * mode ({@code (?x)}) would read the rest of the step pattern as a comment, and an anchor ({@code ^}, {@code $},
     * {@code \A}, {@code \z}, {@code \Z}, {@code \G}) would hold only where the step text starts or ends, so the
     * parameter would never match amid it.
     */
    static @Nullable String unsupported(String regexp) {
        int classDepth = 0;
        int len = regexp.length();
        for (int i = 0; i < len; i++) {
            char c = regexp.charAt(i);
            if (c == '\\' && i + 1 < len) {
                char next = regexp.charAt(i + 1);
                if (next == 'Q') {
                    int quoteEnd = regexp.indexOf("\\E", i + 2);
                    i = quoteEnd < 0 ? len : quoteEnd + 1;
                    continue;
                }
                boolean numbered = next >= '1' && next <= '9';
                boolean named = next == 'k' && i + 2 < len && regexp.charAt(i + 2) == '<';
                if (classDepth == 0 && (numbered || named)) {
                    return "a backreference";
                }
                if (classDepth == 0 && "AzZG".indexOf(next) >= 0) {
                    return "an anchor \\" + next;
                }
                i++;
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
                if (next < len && regexp.charAt(next) == '^') {
                    next++;
                }
                if (next < len && regexp.charAt(next) == ']') {
                    next++;
                }
                i = next - 1;
                continue;
            }
            if (c == '(' && i + 1 < len && regexp.charAt(i + 1) == '?' && turnsOnComments(regexp, i + 2)) {
                return "comments mode (?x)";
            }
            if (c == '^' || c == '$') {
                return "an anchor " + c;
            }
        }
        return null;
    }

    /** Whether the flags at {@code from}, as in {@code (?ix)} or {@code (?x-s:...)}, turn comments mode on. */
    private static boolean turnsOnComments(String regexp, int from) {
        boolean on = true;
        boolean comments = false;
        for (int i = from; i < regexp.length(); i++) {
            char c = regexp.charAt(i);
            if (c == ')' || c == ':') {
                return comments;
            }
            if (c == '-') {
                on = false;
            } else if (Character.isLetter(c)) {
                comments |= on && c == 'x';
            } else {
                return false;
            }
        }
        return false;
    }

    /**
     * Appends {@code regexp} with each of its capturing groups made non-capturing, but for the {@code keep}th, which
     * stays capturing (none when {@code keep} is {@code 0}). A {@link ParameterTypeSchema} has checked that it has
     * that group and no construct that cannot stand inside another pattern.
     */
    static void appendKeepingOneGroup(StringBuilder out, String regexp, int keep) {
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
                } else {
                    out.append("(?:");
                }
                continue;
            }
            out.append(c);
        }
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

    /**
     * The source text of each outermost capturing group, by its 1-based group number: the regexp a
     * {@code @ParameterType} may match, as Cucumber looks parameter types up by regexp.
     */
    static Map<Integer, String> outermostGroupSources(String regex) {
        Map<Integer, String> sources = new LinkedHashMap<>();
        record Frame(int number, int contentStart, boolean outer) {}

        ArrayDeque<Frame> open = new ArrayDeque<>();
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
                boolean named = isNamedGroup(regex, i);
                boolean capturing = i + 1 >= len || regex.charAt(i + 1) != '?' || named;
                int contentStart = i + 1;
                if (named) {
                    int nameEnd = regex.indexOf('>', i + 3);
                    if (nameEnd > 0) {
                        contentStart = nameEnd + 1;
                    }
                }
                boolean outer = capturing && capturingDepth == 0;
                if (capturing) {
                    number++;
                    capturingDepth++;
                }
                open.push(new Frame(capturing ? number : 0, contentStart, outer));
            } else if (c == ')' && !open.isEmpty()) {
                Frame frame = open.pop();
                if (frame.number() != 0) {
                    capturingDepth--;
                    if (frame.outer()) {
                        sources.put(frame.number(), regex.substring(frame.contentStart(), i));
                    }
                }
            }
        }
        return sources;
    }

}

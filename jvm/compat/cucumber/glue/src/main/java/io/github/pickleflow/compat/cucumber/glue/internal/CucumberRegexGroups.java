package io.github.pickleflow.compat.cucumber.glue.internal;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Makes a Cucumber step's regular expression pass what Cucumber passes. Both pass one argument per outermost group,
 * but for an outermost group holding groups of its own Cucumber passes its first inner group, where PickleFlow passes
 * the whole group: such an outer group, and its inner groups but the first, become non-capturing, so that the first
 * inner group is the outermost one PickleFlow passes. The expression matches what it matched; a report names the
 * inner group where Cucumber names the whole outer one.
 *
 * <p>An expression with a back reference is left as it is, as the groups it counts would change.</p>
 */
public final class CucumberRegexGroups {

    private static final Pattern BACK_REFERENCE = Pattern.compile("\\\\(?:[1-9]|k<)");

    private CucumberRegexGroups() {}

    /** A capturing group: where its {@code (} is, how its name is written, and its capturing children. */
    private static final class Group {
        private final int open;
        private final int prefixEnd;
        private final List<Group> children = new ArrayList<>();

        Group(int open, int prefixEnd) {
            this.open = open;
            this.prefixEnd = prefixEnd;
        }
    }

    /**
     * @param regex a Cucumber step's regular expression
     * @return it, with the groups Cucumber passes as the outermost ones
     */
    public static String asCucumberPasses(String regex) {
        if (BACK_REFERENCE.matcher(regex).find()) {
            return regex;
        }
        List<Group> outermost = parse(regex);
        List<Group> uncaptured = new ArrayList<>();
        for (Group group : outermost) {
            if (!group.children.isEmpty()) {
                uncaptured.add(group);
                for (Group other : group.children.subList(1, group.children.size())) {
                    addWithDescendants(other, uncaptured);
                }
            }
        }
        if (uncaptured.isEmpty()) {
            return regex;
        }
        uncaptured.sort((one, other) -> Integer.compare(other.open, one.open));
        StringBuilder rewritten = new StringBuilder(regex);
        for (Group group : uncaptured) {
            rewritten.replace(group.open, group.prefixEnd, "(?:");
        }
        return rewritten.toString();
    }

    private static void addWithDescendants(Group group, List<Group> into) {
        into.add(group);
        for (Group child : group.children) {
            addWithDescendants(child, into);
        }
    }

    /** The capturing groups of {@code regex} as a tree, its outermost ones returned. */
    private static List<Group> parse(String regex) {
        List<Group> outermost = new ArrayList<>();
        // the capturing group each open parenthesis belongs to; null for a non-capturing one
        List<@Nullable Group> open = new ArrayList<>();
        int length = regex.length();
        boolean inClass = false;
        for (int i = 0; i < length; i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                if (i + 1 < length && regex.charAt(i + 1) == 'Q') {
                    int end = regex.indexOf("\\E", i + 2);
                    i = end < 0 ? length : end + 1;
                } else {
                    i++;
                }
                continue;
            }
            if (inClass) {
                inClass = c != ']';
                continue;
            }
            if (c == '[') {
                inClass = true;
                // a ] first in a class is part of it
                if (i + 1 < length && regex.charAt(i + 1) == '^') {
                    i++;
                }
                if (i + 1 < length && regex.charAt(i + 1) == ']') {
                    i++;
                }
                continue;
            }
            if (c == '(') {
                int prefixEnd = capturingPrefixEnd(regex, i);
                Group group = prefixEnd < 0 ? null : new Group(i, prefixEnd);
                if (group != null) {
                    Group parent = innermost(open);
                    if (parent == null) {
                        outermost.add(group);
                    } else {
                        parent.children.add(group);
                    }
                }
                open.add(group);
            } else if (c == ')' && !open.isEmpty()) {
                open.remove(open.size() - 1);
            }
        }
        return outermost;
    }

    private static @Nullable Group innermost(List<@Nullable Group> open) {
        for (int i = open.size() - 1; i >= 0; i--) {
            Group group = open.get(i);
            if (group != null) {
                return group;
            }
        }
        return null;
    }

    /**
     * Where the opening of the group at {@code at} ends when it captures: after {@code (}, or after a name's
     * {@code >}; {@code -1} when it does not capture.
     */
    private static int capturingPrefixEnd(String regex, int at) {
        if (at + 1 >= regex.length() || regex.charAt(at + 1) != '?') {
            return at + 1;
        }
        if (at + 3 < regex.length() && regex.charAt(at + 2) == '<'
                && regex.charAt(at + 3) != '=' && regex.charAt(at + 3) != '!') {
            int close = regex.indexOf('>', at + 3);
            return close < 0 ? -1 : close + 1;
        }
        return -1;
    }
}

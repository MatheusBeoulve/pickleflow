package io.github.pickleflow.gherkin.syntax;

import java.util.Locale;

/**
 * How well a name matches what is typed of it, ignoring case: as a prefix ({@code Ret} for {@code RetryPolicy}), by
 * the starts of its words ({@code rp}, {@code RePo}, {@code pol}), or, from two letters on, anywhere in it
 * ({@code try}).
 */
final class NameMatch {

    /** The name starts with what is typed, or nothing is typed. */
    static final int PREFIX = 0;
    /** What is typed runs along the starts of the name's words. */
    static final int WORD_STARTS = 1;
    /** What is typed is somewhere in the name. */
    static final int SUBSTRING = 2;
    /** The name does not match. */
    static final int NONE = -1;

    /** One typed letter is in too many names to match anywhere in them. */
    private static final int MIN_SUBSTRING = 2;
    /** Longer typed text is matched as a prefix or substring only, so word-start matching stays cheap. */
    private static final int MAX_WORD_START_PATTERN = 32;

    private NameMatch() {}

    /**
     * @param name  a candidate's name
     * @param typed what is typed of it
     * @return {@link #PREFIX}, {@link #WORD_STARTS}, {@link #SUBSTRING} or {@link #NONE}
     */
    static int rank(String name, String typed) {
        if (typed.isEmpty()) {
            return PREFIX;
        }
        String lowerName = name.toLowerCase(Locale.ROOT);
        String lowerTyped = typed.toLowerCase(Locale.ROOT);
        if (lowerName.startsWith(lowerTyped)) {
            return PREFIX;
        }
        if (typed.length() <= MAX_WORD_START_PATTERN && wordStarts(name, 0, lowerTyped, 0, true)) {
            return WORD_STARTS;
        }
        return typed.length() >= MIN_SUBSTRING && lowerName.contains(lowerTyped) ? SUBSTRING : NONE;
    }

    /** Whether {@code typed[t..]} matches {@code name[n..]}, each run of it starting a word or going on a run. */
    private static boolean wordStarts(String name, int n, String typed, int t, boolean wordStartOnly) {
        if (t == typed.length()) {
            return true;
        }
        char wanted = typed.charAt(t);
        if (!wordStartOnly && n < name.length() && same(name.charAt(n), wanted)
                && wordStarts(name, n + 1, typed, t + 1, false)) {
            return true;
        }
        for (int at = wordStartOnly ? n : n + 1; at < name.length(); at++) {
            if (isWordStart(name, at) && same(name.charAt(at), wanted)
                    && wordStarts(name, at + 1, typed, t + 1, false)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWordStart(String name, int at) {
        if (at == 0) {
            return true;
        }
        char c = name.charAt(at);
        char before = name.charAt(at - 1);
        if (!Character.isLetterOrDigit(before)) {
            return Character.isLetterOrDigit(c);
        }
        return (Character.isUpperCase(c) && !Character.isUpperCase(before))
                || (Character.isDigit(c) && !Character.isDigit(before));
    }

    private static boolean same(char a, char b) {
        return Character.toLowerCase(a) == Character.toLowerCase(b);
    }
}

package io.github.pickleflow.gherkin.model.step;

import org.jspecify.annotations.Nullable;

/** What a placeholder writes before and after the name in it. */
record PlaceholderFrame(String prefix, String suffix) {

    /**
     * The marks around the name in {@code placeholder}: what comes before its first letter, digit or {@code _}, and
     * after its last. It is {@code null} when nothing comes before, as in {@code NUM}, or no name is between, as in
     * {@code {}}.
     */
    static @Nullable PlaceholderFrame of(String placeholder) {
        int start = 0;
        while (start < placeholder.length() && !isNameChar(placeholder.charAt(start))) {
            start++;
        }
        int end = placeholder.length();
        while (end > start && !isNameChar(placeholder.charAt(end - 1))) {
            end--;
        }
        return start == 0 || start == end ? null : new PlaceholderFrame(placeholder.substring(0, start),
                placeholder.substring(end));
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}

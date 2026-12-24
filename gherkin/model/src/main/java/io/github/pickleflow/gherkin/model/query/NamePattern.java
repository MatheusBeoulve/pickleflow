package io.github.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * A name pattern of the Query Language: a glob when it contains {@code *} (any run of characters) or {@code ?}
 * (one character), matched against the whole name, otherwise a substring. Both ignore case, and {@code *} or an
 * empty pattern matches every name.
 *
 * @since 0.1.0
 */
public final class NamePattern {

    private final String text;
    /** The glob's code points, when the text is one. */
    private final int @Nullable [] glob;
    private final String lowerText;

    private NamePattern(String text) {
        this.text = text;
        this.lowerText = text.toLowerCase(Locale.ROOT);
        this.glob = text.indexOf('*') >= 0 || text.indexOf('?') >= 0 ? text.codePoints().toArray() : null;
    }

    /**
     * @param text pattern text (trimmed)
     * @return the pattern
     */
    public static NamePattern of(String text) {
        return new NamePattern(Objects.requireNonNull(text, "pattern must not be null").trim());
    }

    /**
     * @return the pattern text
     */
    public String text() {
        return text;
    }

    /**
     * Whether {@code name} matches this pattern.
     *
     * @param name name to test, or {@code null}
     * @return {@code false} for {@code null}
     */
    public boolean matches(@Nullable String name) {
        if (name == null) {
            return false;
        }
        if (text.isEmpty() || text.equals("*")) {
            return true;
        }
        String candidate = name.trim();
        return glob != null
                ? globMatches(glob, candidate.codePoints().toArray())
                : candidate.toLowerCase(Locale.ROOT).contains(lowerText);
    }

    /**
     * Whether {@code name} matches {@code glob} as a whole, in time bounded by their lengths' product: each {@code *}
     * first matches nothing, and on a mismatch the last one met takes one more character instead of retrying the
     * earlier ones, as a later {@code *} can take whatever they would have.
     */
    private static boolean globMatches(int[] glob, int[] name) {
        int g = 0;
        int n = 0;
        int star = -1;
        int resume = 0;
        while (n < name.length) {
            if (g < glob.length && glob[g] == '*') {
                star = g++;
                resume = n;
            } else if (g < glob.length && (glob[g] == '?' || sameIgnoringCase(glob[g], name[n]))) {
                g++;
                n++;
            } else if (star >= 0) {
                g = star + 1;
                n = ++resume;
            } else {
                return false;
            }
        }
        while (g < glob.length && glob[g] == '*') {
            g++;
        }
        return g == glob.length;
    }

    /** Whether two code points are the same letter ignoring case, as a case-insensitive Unicode regex compares them. */
    private static boolean sameIgnoringCase(int a, int b) {
        return a == b || Character.toLowerCase(Character.toUpperCase(a))
                == Character.toLowerCase(Character.toUpperCase(b));
    }

    @Override
    public boolean equals(@Nullable Object o) {
        return this == o || (o instanceof NamePattern that && text.equals(that.text));
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}

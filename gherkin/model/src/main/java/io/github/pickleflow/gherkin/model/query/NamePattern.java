package io.github.pickleflow.gherkin.model.query;

import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A name pattern of the Query Language: a glob when it contains {@code *} (any run of characters) or {@code ?}
 * (one character), matched against the whole name, otherwise a substring. Both ignore case, and {@code *} or an
 * empty pattern matches every name.
 *
 * @since 0.1.0
 */
public final class NamePattern {

    private final String text;
    private final @Nullable Pattern glob;
    private final String lowerText;

    private NamePattern(String text) {
        this.text = text;
        this.lowerText = text.toLowerCase(Locale.ROOT);
        this.glob = text.indexOf('*') >= 0 || text.indexOf('?') >= 0 ? compileGlob(text) : null;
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
                ? glob.matcher(candidate).matches()
                : candidate.toLowerCase(Locale.ROOT).contains(lowerText);
    }

    private static Pattern compileGlob(String text) {
        StringBuilder regex = new StringBuilder();
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '*' || c == '?') {
                if (!literal.isEmpty()) {
                    regex.append(Pattern.quote(literal.toString()));
                    literal.setLength(0);
                }
                regex.append(c == '*' ? ".*" : ".");
            } else {
                literal.append(c);
            }
        }
        if (!literal.isEmpty()) {
            regex.append(Pattern.quote(literal.toString()));
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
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

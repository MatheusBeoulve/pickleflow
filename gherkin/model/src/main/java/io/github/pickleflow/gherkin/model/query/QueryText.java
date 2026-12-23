package io.github.pickleflow.gherkin.model.query;

import io.github.pickleflow.gherkin.model.tag.TagType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The lexical rules of Query Language text: which characters make up tag names and bare words, where operators are,
 * how values are rendered as literals that a parser reads back, and how {@link TagType} filter expressions are
 * formatted.
 *
 * @since 0.1.0
 */
public final class QueryText {

    private QueryText() {}

    /**
     * @param value a value
     * @return {@code value} as a bare word when it reads as one word, otherwise as a double-quoted string with
     *         {@code "} and {@code \} escaped
     */
    public static String literal(String value) {
        return isWord(value) ? value : quoted(value);
    }

    /**
     * @param value a value
     * @return {@code value} as a double-quoted string with {@code "} and {@code \} escaped
     */
    public static String quoted(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static boolean isWord(String value) {
        if (value.isEmpty() || value.charAt(0) == '@' || value.charAt(0) == '!') {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.equals("and") || lower.equals("or") || lower.equals("not")) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            if (endsWord(value, i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * @param c a character
     * @return whether it can be part of a tag name
     */
    public static boolean isTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    /**
     * @param s a text
     * @param i an index into it
     * @return the length of the comparison operator starting at {@code i}, or {@code 0}
     */
    public static int operatorLength(String s, int i) {
        char c = s.charAt(i);
        boolean equalsNext = i + 1 < s.length() && s.charAt(i + 1) == '=';
        return switch (c) {
            case '=', '<', '>' -> equalsNext ? 2 : 1;
            case '!', '~' -> equalsNext ? 2 : 0;
            default -> 0;
        };
    }

    /**
     * @param s a text
     * @param i an index into it
     * @return whether the character at {@code i} ends a bare word (or cannot be part of one)
     */
    public static boolean endsWord(String s, int i) {
        char c = s.charAt(i);
        if (Character.isWhitespace(c) || "(){}:,\"'".indexOf(c) >= 0) {
            return true;
        }
        if (operatorLength(s, i) > 0) {
            return true;
        }
        char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
        return (c == '&' && next == '&') || (c == '|' && next == '|');
    }

    /**
     * Wraps non-blank query text in parentheses; returns {@code ""} when blank.
     *
     * @param query query expression text
     * @return parenthesized trimmed query, or {@code ""} when blank
     * @since 0.1.0
     */
    public static String parenthesize(String query) {
        Objects.requireNonNull(query, "query");
        String trimmed = query.strip();
        return trimmed.isEmpty() ? "" : "(" + trimmed + ")";
    }

    /**
     * Joins non-blank query conditions with {@code " and "}; returns {@code ""} when none are non-blank.
     *
     * @param conditions condition expressions
     * @return combined Query Language expression, or {@code ""}
     * @since 0.1.0
     */
    public static String andAll(List<String> conditions) {
        Objects.requireNonNull(conditions, "conditions");
        List<String> nonBlank = new ArrayList<>(conditions.size());
        for (String condition : conditions) {
            if (!condition.isBlank()) {
                nonBlank.add(condition);
            }
        }
        return String.join(" and ", nonBlank);
    }

    /**
     * Renders a Query Language tag predicate matching any of {@code tagType}'s names and all given
     * {@code explicitAttributes}.
     *
     * @param tagType            the tag's schema
     * @param explicitAttributes attribute values keyed by canonical attribute name
     * @return Query Language predicate matching the tag
     * @since 0.1.0
     */
    public static String tagQuery(TagType tagType, Map<String, ?> explicitAttributes) {
        Objects.requireNonNull(tagType, "tagType");
        Objects.requireNonNull(explicitAttributes, "explicitAttributes");
        List<String> names = tagType.names();
        String args;
        if (explicitAttributes.isEmpty()) {
            args = "";
        } else if (explicitAttributes.size() == 1
                && explicitAttributes.containsKey("value")
                && tagType.attributes().size() == 1) {
            Object val = explicitAttributes.get("value");
            args = val instanceof List<?> list ? formatAttributeList("value", list) : formatQueryValue(val);
        } else {
            List<String> items = new ArrayList<>();
            explicitAttributes.forEach((key, val) -> {
                if (val instanceof List<?> list) {
                    for (Object item : list) {
                        items.add(key + " = " + formatQueryValue(item));
                    }
                } else {
                    items.add(key + " = " + formatQueryValue(val));
                }
            });
            args = String.join(", ", items);
        }
        if (args.isEmpty()) {
            return names.size() == 1
                    ? "@" + names.get(0)
                    : "(" + names.stream().map(n -> "@" + n).collect(Collectors.joining(" or ")) + ")";
        }
        return names.size() == 1
                ? "@" + names.get(0) + "(" + args + ")"
                : "(" + names.stream().map(n -> "@" + n + "(" + args + ")").collect(Collectors.joining(" or ")) + ")";
    }

    private static String formatAttributeList(String key, List<?> list) {
        return list.stream().map(item -> key + " = " + formatQueryValue(item)).collect(Collectors.joining(", "));
    }

    private static String formatQueryValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            String inner = map.entrySet().stream()
                    .map(entry -> entry.getKey() + " = " + formatQueryValue(entry.getValue()))
                    .collect(Collectors.joining(", "));
            return "{ " + inner + " }";
        }
        if (value instanceof Boolean || value instanceof Number) {
            return String.valueOf(value);
        }
        return quoted(String.valueOf(value));
    }
}

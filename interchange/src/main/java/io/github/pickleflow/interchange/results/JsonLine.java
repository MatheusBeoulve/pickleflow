package io.github.pickleflow.interchange.results;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Writes plain data as compact JSON on one line, as newline-delimited JSON needs it, for producers with no JSON
 * library of their own.
 *
 * @since 0.1.0
 */
public final class JsonLine {

    private JsonLine() {}

    /**
     * @param data maps with text keys, lists, texts, numbers, booleans and {@code null}s
     * @return it as JSON, with no line break
     * @throws IllegalArgumentException if it holds something else, or a number that is not finite
     */
    public static String write(@Nullable Object data) {
        StringBuilder out = new StringBuilder(256);
        value(data, out);
        return out.toString();
    }

    private static void value(@Nullable Object data, StringBuilder out) {
        switch (data) {
            case null -> out.append("null");
            case String text -> string(text, out);
            case Boolean bool -> out.append(bool);
            case Double number when !Double.isFinite(number) ->
                    throw new IllegalArgumentException("not a JSON number: " + number);
            case Float number when !Float.isFinite(number) ->
                    throw new IllegalArgumentException("not a JSON number: " + number);
            case Number number -> out.append(number);
            case Map<?, ?> map -> {
                out.append('{');
                boolean first = true;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    if (!(entry.getKey() instanceof String key)) {
                        throw new IllegalArgumentException("not a JSON key: " + entry.getKey());
                    }
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    string(key, out);
                    out.append(':');
                    value(entry.getValue(), out);
                }
                out.append('}');
            }
            case List<?> list -> {
                out.append('[');
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    value(list.get(i), out);
                }
                out.append(']');
            }
            default -> throw new IllegalArgumentException("not JSON data: " + data.getClass().getName());
        }
    }

    private static void string(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    // line and paragraph separators too, which some readers take for line breaks
                    if (c < 0x20 || c == ' ' || c == ' ') {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}

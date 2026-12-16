package io.pickleflow.processor;

import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Serializes plain data produced by {@link io.pickleflow.gherkin.model.vocabulary.Vocabularies#write} to UTF-8 JSON.
 */
final class VocabularyJson {

    private VocabularyJson() {}

    static String write(Map<String, ?> data) {
        StringBuilder out = new StringBuilder(1024);
        writeObject(data, 0, out);
        out.append('\n');
        return out.toString();
    }

    static String sha256(String json) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is in every Java runtime", e);
        }
    }

    private static void writeValue(@Nullable Object value, int indent, StringBuilder out) {
        switch (value) {
            case null -> out.append("null");
            case Map<?, ?> map -> writeObject(map, indent, out);
            case List<?> list -> writeArray(list, indent, out);
            case String text -> writeString(text, out);
            case Boolean flag -> out.append(flag.booleanValue());
            case Number number -> out.append(number);
            default -> writeString(String.valueOf(value), out);
        }
    }

    private static void writeObject(Map<?, ?> map, int indent, StringBuilder out) {
        if (map.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append("{\n");
        Iterator<? extends Map.Entry<?, ?>> entries = map.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<?, ?> entry = entries.next();
            indent(indent + 2, out);
            writeString(String.valueOf(entry.getKey()), out);
            out.append(": ");
            writeValue(entry.getValue(), indent + 2, out);
            if (entries.hasNext()) {
                out.append(',');
            }
            out.append('\n');
        }
        indent(indent, out);
        out.append('}');
    }

    private static void writeArray(List<?> list, int indent, StringBuilder out) {
        if (list.isEmpty()) {
            out.append("[]");
            return;
        }
        out.append("[\n");
        for (int i = 0; i < list.size(); i++) {
            indent(indent + 2, out);
            writeValue(list.get(i), indent + 2, out);
            if (i + 1 < list.size()) {
                out.append(',');
            }
            out.append('\n');
        }
        indent(indent, out);
        out.append(']');
    }

    private static void writeString(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        out.append(ch);
                    }
                }
            }
        }
        out.append('"');
    }

    private static void indent(int spaces, StringBuilder out) {
        out.append(" ".repeat(spaces));
    }
}

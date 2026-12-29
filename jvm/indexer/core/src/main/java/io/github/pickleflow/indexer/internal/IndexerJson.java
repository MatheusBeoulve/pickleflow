package io.github.pickleflow.indexer.internal;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Streaming UTF-8 JSON serializer for vocabulary, bindings, diagnostics, and code catalogs emitted by the indexer.
 */
public final class IndexerJson {

    private static final int MAX_CACHED_INDENT = 32;
    private static final String[] INDENTS = buildIndents();

    private IndexerJson() {}

    public static String write(Map<String, ?> data) {
        StringBuilder out = new StringBuilder(1024);
        try {
            writeTo(data, out);
        } catch (IOException e) {
            throw new AssertionError("StringBuilder never throws IOException", e);
        }
        return out.toString();
    }

    static void writeTo(Map<String, ?> data, Appendable out) throws IOException {
        writeObject(data, 0, out);
        out.append('\n');
    }

    public static String sha256(String json) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is in every Java runtime", e);
        }
    }

    private static void writeValue(@Nullable Object value, int indent, Appendable out) throws IOException {
        switch (value) {
            case null -> out.append("null");
            case Map<?, ?> map -> writeObject(map, indent, out);
            case List<?> list -> writeArray(list, indent, out);
            case String text -> writeString(text, out);
            case Boolean flag -> out.append(flag.toString());
            case Number number -> out.append(number.toString());
            default -> writeString(String.valueOf(value), out);
        }
    }

    private static void writeObject(Map<?, ?> map, int indent, Appendable out) throws IOException {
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

    private static void writeArray(List<?> list, int indent, Appendable out) throws IOException {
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

    private static void writeString(String text, Appendable out) throws IOException {
        out.append('"');
        int start = 0;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char ch = text.charAt(i);
            String escaped = switch (ch) {
                case '"' -> "\\\"";
                case '\\' -> "\\\\";
                case '\b' -> "\\b";
                case '\f' -> "\\f";
                case '\n' -> "\\n";
                case '\r' -> "\\r";
                case '\t' -> "\\t";
                default -> ch < 0x20 ? String.format(Locale.ROOT, "\\u%04x", (int) ch) : null;
            };
            if (escaped != null) {
                if (i > start) {
                    out.append(text, start, i);
                }
                out.append(escaped);
                start = i + 1;
            }
        }
        if (start < length) {
            out.append(text, start, length);
        }
        out.append('"');
    }

    private static void indent(int spaces, Appendable out) throws IOException {
        if (spaces < INDENTS.length) {
            out.append(INDENTS[spaces]);
            return;
        }
        int remaining = spaces;
        String max = INDENTS[INDENTS.length - 1];
        while (remaining >= max.length()) {
            out.append(max);
            remaining -= max.length();
        }
        if (remaining > 0) {
            out.append(INDENTS[remaining]);
        }
    }

    private static String[] buildIndents() {
        String[] indents = new String[MAX_CACHED_INDENT + 1];
        indents[0] = "";
        for (int i = 1; i < indents.length; i++) {
            indents[i] = indents[i - 1] + ' ';
        }
        return indents;
    }
}

package io.github.pickleflow.glue.tck;

import org.jspecify.annotations.Nullable;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Writes plain data as indented JSON, a value per line, so goldens diff line by line. */
final class ContractJson {

    private ContractJson() {}

    static String write(@Nullable Object data) {
        StringBuilder out = new StringBuilder(1024);
        value(data, 0, out);
        return out.append('\n').toString();
    }

    private static void value(@Nullable Object data, int indent, StringBuilder out) {
        switch (data) {
            case null -> out.append("null");
            case Map<?, ?> map -> object(map, indent, out);
            case List<?> list -> array(list, indent, out);
            case String text -> string(text, out);
            case Boolean flag -> out.append(flag);
            case Number number -> out.append(number);
            default -> throw new IllegalArgumentException("not plain data: " + data.getClass().getName());
        }
    }

    private static void object(Map<?, ?> map, int indent, StringBuilder out) {
        if (map.isEmpty()) {
            out.append("{}");
            return;
        }
        out.append("{\n");
        Iterator<? extends Map.Entry<?, ?>> entries = map.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<?, ?> entry = entries.next();
            out.append("  ".repeat(indent + 1));
            string(String.valueOf(entry.getKey()), out);
            out.append(": ");
            value(entry.getValue(), indent + 1, out);
            out.append(entries.hasNext() ? ",\n" : "\n");
        }
        out.append("  ".repeat(indent)).append('}');
    }

    private static void array(List<?> list, int indent, StringBuilder out) {
        if (list.isEmpty()) {
            out.append("[]");
            return;
        }
        out.append("[\n");
        for (int i = 0; i < list.size(); i++) {
            out.append("  ".repeat(indent + 1));
            value(list.get(i), indent + 1, out);
            out.append(i + 1 < list.size() ? ",\n" : "\n");
        }
        out.append("  ".repeat(indent)).append(']');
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
                default -> {
                    if (c < 0x20) {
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

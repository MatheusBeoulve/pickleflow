package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.Completions.TabStop;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.gherkin.syntax.TagLookups.findAttribute;

/**
 * Writes the snippet a tag completion inserts: the attributes the tag requires, each with a placeholder or its
 * default, and a nested tag's own in turn, to a bounded depth.
 */
final class TagSnippets {

    /** How deep a nested object's required attributes are written out when inserting. */
    private static final int MAX_SNIPPET_DEPTH = 4;

    private TagSnippets() {}

    /** Inserted text with the parts to fill in. */
    static final class Snippet {
        private final StringBuilder text = new StringBuilder();
        private final List<TabStop> stops = new ArrayList<>();

        Snippet append(String part) {
            text.append(part);
            return this;
        }

        Snippet stop(String name, String value, List<String> choices) {
            int start = text.length();
            text.append(value);
            stops.add(new TabStop(start, text.length(), name, choices));
            return this;
        }

        String text() {
            return text.toString();
        }

        List<TabStop> stops() {
            return stops;
        }
    }

    /** {@code a = 1, b = "|"}, or the lone value of a type whose one required attribute takes it. */
    static void appendAssignments(Snippet out, List<TagAttribute> required, int depth) {
        if (required.size() == 1 && "value".equals(required.get(0).name())) {
            appendValue(out, required.get(0), null, depth);
            return;
        }
        for (int i = 0; i < required.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(required.get(i).name()).append(" = ");
            appendValue(out, required.get(i), null, depth);
        }
    }

    /** A value for {@code attr}: {@code defaultValue} if given, else a placeholder, as a tab stop. */
    static void appendValue(Snippet out, TagAttribute attr, @Nullable Object defaultValue, int depth) {
        AttributeType type = attr.type();
        String name = attr.name();
        if (type.array()) {
            out.append("[").stop(name, "", choices(type)).append("]");
            return;
        }
        switch (type.kind()) {
            case STRING, CHAR, CLASS -> out.append("\"")
                    .stop(name, defaultValue == null ? "" : escape(String.valueOf(defaultValue)), List.of())
                    .append("\"");
            case BOOLEAN -> out.stop(name, defaultValue == null ? "false" : String.valueOf(defaultValue),
                    choices(type));
            case BYTE, SHORT, INT, LONG -> out.stop(name, defaultValue == null ? "0" : String.valueOf(defaultValue),
                    List.of());
            case FLOAT, DOUBLE -> out.stop(name, defaultValue == null ? "0.0" : String.valueOf(defaultValue),
                    List.of());
            case ENUM -> out.stop(name, defaultValue != null ? String.valueOf(defaultValue)
                    : type.constants().isEmpty() ? "" : type.constants().get(0), choices(type));
            case TAG -> appendObject(out, type.nested(), depth + 1);
        }
    }

    /** {@code { a = 1 }} with the nested type's required attributes, or {@code { | }} when it requires none. */
    static void appendObject(Snippet out, @Nullable TagType nested, int depth) {
        if (nested == null || nested.attributes().isEmpty() || depth > MAX_SNIPPET_DEPTH) {
            out.append("{}");
            return;
        }
        List<TagAttribute> required = requiredAttributes(nested);
        out.append("{ ");
        if (required.isEmpty()) {
            out.stop(nested.name(), "", List.of());
        } else {
            appendAssignments(out, required, depth);
        }
        out.append(" }");
    }

    private static List<String> choices(AttributeType type) {
        return switch (type.kind()) {
            case ENUM -> type.constants();
            case BOOLEAN -> List.of("true", "false");
            default -> List.of();
        };
    }

    static String quote(String text) {
        return "\"" + escape(text) + "\"";
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** The required attributes of {@code type}, an attribute and its aliases counting once. */
    static List<TagAttribute> requiredAttributes(TagType type) {
        Set<String> covered = new HashSet<>();
        List<TagAttribute> required = new ArrayList<>();
        for (TagAttribute attr : type.attributes()) {
            if (attr.required() && !covered.contains(attr.name())
                    && attr.aliases().stream().noneMatch(covered::contains)) {
                required.add(attr);
                covered.add(attr.name());
                covered.addAll(attr.aliases());
            }
        }
        return required;
    }

    /** The attribute a lone value feeds: {@code value}, or the only attribute of a type that declares one. */
    static Optional<TagAttribute> loneValueAttribute(TagType type) {
        Optional<TagAttribute> value = findAttribute(type, "value");
        if (value.isPresent()) {
            return value;
        }
        return type.attributes().size() == 1 ? Optional.of(type.attributes().get(0)) : Optional.empty();
    }
}

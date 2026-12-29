package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** How completions and hovers describe a tag: its signature, its documentation, and those of its attributes. */
final class TagDescriptions {

    /** How long a description may be to stand in for a tag's detail. */
    private static final int MAX_DETAIL_LENGTH = 48;

    private TagDescriptions() {}

    /** {@code (team: String, mode: Mode = READ)}, or empty for a type without attributes. */
    static String attributesTail(TagType type) {
        if (type.attributes().isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("(");
        appendAttributesSignature(out, type.attributes());
        return out.append(')').toString();
    }

    /** {@code : int = 2}, {@code : String}. */
    static String attributeTail(TagAttribute attr) {
        return ": " + attr.type().written()
                + (attr.required() ? "" : " = " + formatDefault(attr.type(), attr.defaultValue()));
    }

    /** The first line of a description, shortened to fit a detail column. */
    static String shortDescription(String description) {
        String line = description.strip();
        int newline = line.indexOf('\n');
        if (newline >= 0) {
            line = line.substring(0, newline).strip();
        }
        return line.length() <= MAX_DETAIL_LENGTH ? line : line.substring(0, MAX_DETAIL_LENGTH - 1) + "…";
    }

    static String tagSignature(TagType type) {
        StringBuilder out = new StringBuilder("@").append(type.name());
        List<TagAttribute> attrs = type.attributes();
        if (!attrs.isEmpty()) {
            out.append('(');
            appendAttributesSignature(out, attrs);
            out.append(')');
        }
        if (!type.targets().isEmpty()) {
            out.append(" [");
            for (int i = 0; i < type.targets().size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(type.targets().get(i).name());
            }
            out.append(']');
        }
        if (!type.required().isEmpty()) {
            out.append(" required on [");
            for (int i = 0; i < type.required().size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(type.required().get(i).name());
            }
            out.append(']');
        }
        return out.toString();
    }

    private static void appendAttributesSignature(StringBuilder out, List<TagAttribute> attrs) {
        for (int i = 0; i < attrs.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            TagAttribute attr = attrs.get(i);
            out.append(attr.name()).append(": ").append(attr.type().written());
            if (!attr.required()) {
                out.append(" = ").append(formatDefault(attr.type(), attr.defaultValue()));
            }
        }
    }

    static String tagDocumentation(TagType type) {
        if (!type.deprecated()) {
            return type.description();
        }
        if (type.description().isEmpty()) {
            return "Deprecated: " + type.deprecatedReason();
        }
        return type.description() + "\n\nDeprecated: " + type.deprecatedReason();
    }

    static String attributeSignature(TagAttribute attr) {
        return attr.type().written()
                + (attr.required() ? " (required)" : " = " + formatDefault(attr.type(), attr.defaultValue()));
    }

    static String attributeDocumentation(TagType type, TagAttribute attr) {
        StringBuilder doc = new StringBuilder();
        doc.append(attr.required()
                ? "Required attribute"
                : "Optional attribute (default: `" + formatDefault(attr.type(), attr.defaultValue()) + "`)");
        doc.append(" of `@").append(type.name()).append("` (`").append(attr.type().written()).append("`).");
        if (!attr.aliases().isEmpty()) {
            doc.append("\nAliases: ").append(String.join(", ", attr.aliases()));
        }
        return doc.toString();
    }

    /** A default as a tag writes it: an enum constant bare, text quoted. */
    static String formatDefault(AttributeType type, @Nullable Object value) {
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof String constant) {
            return constant;
        }
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof List<?> list) {
            List<String> constants = new ArrayList<>();
            for (Object item : list) {
                constants.add(String.valueOf(item));
            }
            return "[" + String.join(", ", constants) + "]";
        }
        return formatDefault(value);
    }

    static String formatDefault(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String str) {
            return "\"" + str + "\"";
        }
        if (value instanceof Character ch) {
            return "'" + ch + "'";
        }
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(formatDefault(list.get(i)));
            }
            return out.append(']').toString();
        }
        return String.valueOf(value);
    }
}

package io.github.pickleflow.gherkin.tag;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.syntax.Literals;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

/**
 * The annotation-like tag grammar of Extended Gherkin, read and printed. Reading follows the grammar of
 * {@link GherkinSyntaxParser}, the one editors and the feature parser share.
 *
 * <p>A lone value is stored under {@code value}. Strings are quoted with {@code "} or {@code '} and take Java
 * escapes. Integers are stored as {@link Integer}, {@link Long} or {@link BigInteger} (a {@code L} suffix forces at
 * least {@code Long}); decimals as {@link BigDecimal}; arrays as lists ({@code [...]}); nested {@code { ... }} objects
 * as maps; and any other word (an enum constant such as {@code TimeUnit.SECONDS}, or {@code 250ms}) as a
 * {@link Word}, printed back unquoted.</p>
 *
 * @since 0.1.0
 */
public final class TagSyntax {

    private static final int WRAP_AT = 100;

    /** The most digits a decimal attribute is printed in before it takes an exponent: more than a line holds. */
    private static final int MAX_PLAIN_DECIMAL = WRAP_AT;

    private static final GherkinSyntaxParser PARSER = new GherkinSyntaxParser();

    private TagSyntax() {}

    /**
     * Tags and trailing comments read from tag text.
     *
     * @param tags     tags, in order
     * @param comments comments as offset of their {@code #} and text after it
     */
    public record Reading(List<Tag> tags, List<Map.Entry<Integer, String>> comments) {}

    /**
     * Malformed tag text.
     */
    public static final class Malformed extends GherkinException {

        @Serial
        private static final long serialVersionUID = 1L;

        /** The 0-based offset of the problem in the text read. */
        private final int offset;

        /**
         * @param message what is wrong
         * @param offset  0-based offset of the problem in the text read
         */
        public Malformed(String message, int offset) {
            super(message);
            this.offset = offset;
        }

        /**
         * @return 0-based offset of the problem in the text read
         */
        public int offset() {
            return offset;
        }
    }

    /**
     * @param text one or more tags, possibly over several lines
     * @return the tags and comments
     * @throws Malformed if the text is not tags
     */
    public static Reading read(String text) {
        return read(text, 1, 1);
    }

    /**
     * Reads one tag, such as {@code @Retry(maxAttempts = 3)} or {@code @Issues([{ "1" }, { "2" }])}.
     *
     * @param text the tag
     * @return the tag
     * @throws Malformed if the text is not exactly one tag
     */
    public static Tag parse(String text) {
        List<Tag> tags = read(Objects.requireNonNull(text, "text")).tags();
        if (tags.size() != 1) {
            throw new Malformed("Expected one tag but found " + tags.size(), 0);
        }
        return tags.get(0);
    }

    /**
     * Reads tags from a source, giving each tag the {@linkplain Tag#line() line} and {@linkplain Tag#column() column}
     * of its {@code @} there.
     *
     * @param text   one or more tags, possibly over several lines
     * @param line   the 1-based line of the source the text starts on
     * @param column the 1-based column its first character is in; later lines of the text start at column 1
     * @return the tags and comments
     * @throws Malformed if the text is not tags
     */
    public static Reading read(String text, int line, int column) {
        SyntaxTree tree = PARSER.parseTags(Objects.requireNonNull(text, "text"));
        if (!tree.errors().isEmpty()) {
            Diagnostic error = tree.errors().get(0);
            throw new Malformed(error.message(), error.offset());
        }
        IntFunction<Location> position = offset -> tree.line(offset) == 1
                ? new Location(line, column + offset)
                : new Location(line + tree.line(offset) - 1, tree.column(offset));
        List<Tag> tags = new ArrayList<>();
        SyntaxNode block = tree.root().node(NodeKind.TAGS);
        if (block != null) {
            try {
                block.nodes(NodeKind.TAG).forEach(tag -> tags.add(TagNodes.tag(tag, position)));
            } catch (Literals.LiteralException e) {
                throw new Malformed(Objects.requireNonNullElse(e.getMessage(), "Malformed value"), e.offset());
            }
        }
        List<Map.Entry<Integer, String>> comments = new ArrayList<>();
        for (SyntaxToken token : tree.root().tokens()) {
            if (token.kind() == TokenKind.COMMENT) {
                comments.add(Map.entry(token.offset(), token.text().substring(1)));
            }
        }
        return new Reading(List.copyOf(tags), List.copyOf(comments));
    }

    /**
     * @param tag tag
     * @return the tag on one line
     */
    public static String print(Tag tag) {
        return print(tag, null);
    }

    /**
     * @param tag    tag
     * @param indent indentation of the line the tag starts on
     * @return the tag on one line, or with one attribute per line when that line would pass 100 columns
     */
    public static String printWrapped(Tag tag, String indent) {
        String line = print(tag);
        return indent.length() + line.length() <= WRAP_AT || tag.attributes().size() < 2 ? line : print(tag, indent);
    }

    /**
     * @param value attribute value
     * @return the value as tag syntax reads it back
     * @throws IllegalArgumentException if {@code value} is {@code null}
     */
    public static String printValue(@Nullable Object value) {
        if (value == null) {
            throw new IllegalArgumentException("A tag attribute cannot be null");
        }
        if (value instanceof Word word) {
            return word.text();
        }
        if (value instanceof String || value instanceof Character) {
            return quoted(value.toString());
        }
        if (value instanceof BigDecimal decimal) {
            return printDecimal(decimal);
        }
        if (value instanceof Long whole) {
            return whole + "L";
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value.toString();
        }
        if (value instanceof Enum<?> constant) {
            return constant.name();
        }
        if (value instanceof List<?> items) {
            List<String> printed = new ArrayList<>(items.size());
            items.forEach(item -> printed.add(printValue(item)));
            return "[" + String.join(", ", printed) + "]";
        }
        if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                return "{}";
            }
            if (map.size() == 1 && map.containsKey("value")) {
                return "{ " + printValue(map.get("value")) + " }";
            }
            List<String> printed = new ArrayList<>(map.size());
            map.forEach((name, entry) -> printed.add(name + " = " + printValue(entry)));
            return "{ " + String.join(", ", printed) + " }";
        }
        return quoted(value.toString());
    }

    private static String print(Tag tag, @Nullable String wrapIndent) {
        Map<String, Object> attributes = tag.attributes();
        if (attributes.isEmpty()) {
            return tag.name();
        }
        if (attributes.size() == 1 && attributes.containsKey("value")) {
            return tag.name() + "(" + printValue(attributes.get("value")) + ")";
        }
        String separator = wrapIndent == null ? ", " : ",\n" + wrapIndent + "  ";
        List<String> printed = new ArrayList<>();
        attributes.forEach((name, value) -> printed.add(name + " = " + printValue(value)));
        String open = wrapIndent == null ? "(" : "(\n" + wrapIndent + "  ";
        String close = wrapIndent == null ? ")" : "\n" + wrapIndent + ")";
        return tag.name() + open + String.join(separator, printed) + close;
    }

    /**
     * {@code decimal} written out in digits while that takes at most {@value #MAX_PLAIN_DECIMAL} characters, else with
     * an exponent, which reads back as the same number: a literal such as {@code 1e999999999} would otherwise print
     * as a billion digits.
     */
    private static String printDecimal(BigDecimal decimal) {
        long precision = decimal.precision();
        long scale = decimal.scale();
        long plainLength = scale <= 0 ? precision - scale : Math.max(precision, scale) + 2;
        return plainLength <= MAX_PLAIN_DECIMAL ? decimal.toPlainString() : decimal.toString();
    }

    private static String quoted(String text) {
        StringBuilder out = new StringBuilder("\"");
        text.chars().forEach(c -> out.append(switch (c) {
            case '"' -> "\\\"";
            case '\\' -> "\\\\";
            case '\n' -> "\\n";
            case '\r' -> "\\r";
            case '\t' -> "\\t";
            default -> String.valueOf((char) c);
        }));
        return out.append('"').toString();
    }
}

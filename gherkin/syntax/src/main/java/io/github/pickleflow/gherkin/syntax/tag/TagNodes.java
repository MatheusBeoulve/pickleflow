package io.github.pickleflow.gherkin.syntax.tag;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.Word;
import io.github.pickleflow.gherkin.syntax.Literals;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxElement;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TokenKind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

/**
 * The {@link Tag}s that {@link NodeKind#TAG} nodes of a syntax tree hold. A lone argument is stored under
 * {@code value}; strings and numbers are read by {@link Literals}, {@code true} and {@code false} as booleans, lists as
 * lists, implicit objects ({@link NodeKind#OBJECT}) as maps, and any other word as a {@link Word}.
 *
 * @since 0.1.0
 */
public final class TagNodes {

    private TagNodes() {}

    /**
     * @param tree a syntax tree
     * @param tag  one of its {@link NodeKind#TAG} nodes
     * @return the tag, at the line and column of its {@code @} in the tree's text
     * @throws Literals.LiteralException if a value of the tag cannot be read
     * @throws IllegalArgumentException  if the node is not a tag
     */
    public static Tag tag(SyntaxTree tree, SyntaxNode tag) {
        Objects.requireNonNull(tree, "tree");
        return tag(tag, offset -> new Location(tree.line(offset), tree.column(offset)));
    }

    /**
     * @param tag      a {@link NodeKind#TAG} node
     * @param position the location of an offset of the text the node is in
     * @return the tag, at the location of its {@code @}
     * @throws Literals.LiteralException if a value of the tag cannot be read
     * @throws IllegalArgumentException  if the node is not a tag
     */
    public static Tag tag(SyntaxNode tag, IntFunction<Location> position) {
        SyntaxToken name = Objects.requireNonNull(tag, "tag").token(TokenKind.TAG);
        if (tag.kind() != NodeKind.TAG || name == null) {
            throw new IllegalArgumentException(tag + " is not a tag");
        }
        Location at = position.apply(name.offset());
        Map<String, Object> attributes = new LinkedHashMap<>();
        SyntaxNode arguments = tag.node(NodeKind.ARGUMENTS);
        if (arguments != null) {
            List<SyntaxNode> pairs = arguments.nodes(NodeKind.ATTRIBUTE);
            if (pairs.isEmpty()) {
                values(arguments, false).forEach(value -> attributes.put("value", value(value, position)));
            }
            for (SyntaxNode pair : pairs) {
                SyntaxToken key = pair.token(TokenKind.WORD);
                if (key != null) {
                    values(pair, true).forEach(value -> attributes.put(key.text(), value(value, position)));
                }
            }
        }
        return new Tag(name.text(), attributes, at.line(), at.column());
    }

    /**
     * @param node a node
     * @return whether an {@link NodeKind#ERROR} node is in it, so what it holds may be incomplete
     */
    public static boolean hasError(SyntaxNode node) {
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == NodeKind.ERROR || hasError(child)) {
                return true;
            }
        }
        return false;
    }

    /** The value elements of an argument list, attribute ({@code afterEquals}) or list, in order. */
    private static List<SyntaxElement> values(SyntaxNode node, boolean afterEquals) {
        List<SyntaxElement> values = new ArrayList<>();
        boolean started = !afterEquals;
        for (SyntaxElement child : node.children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.EQUALS) {
                started = true;
            } else if (started && isValue(child)) {
                values.add(child);
            }
        }
        return values;
    }

    private static boolean isValue(SyntaxElement element) {
        return switch (element) {
            case SyntaxToken token -> token.kind() == TokenKind.STRING || token.kind() == TokenKind.NUMBER
                    || token.kind() == TokenKind.WORD;
            case SyntaxNode node -> node.kind() == NodeKind.LIST || node.kind() == NodeKind.OBJECT;
        };
    }

    private static Object value(SyntaxElement value, IntFunction<Location> position) {
        return switch (value) {
            case SyntaxToken token when token.kind() == TokenKind.STRING -> Literals.string(token.text());
            case SyntaxToken token when token.kind() == TokenKind.NUMBER -> Literals.number(token.text());
            case SyntaxToken token -> switch (token.text()) {
                case "true" -> true;
                case "false" -> false;
                default -> new Word(token.text());
            };
            case SyntaxNode node when node.kind() == NodeKind.OBJECT -> object(node, position);
            case SyntaxNode node -> values(node, false).stream().map(item -> value(item, position)).toList();
        };
    }

    private static Map<String, Object> object(SyntaxNode node, IntFunction<Location> position) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        List<SyntaxNode> pairs = node.nodes(NodeKind.ATTRIBUTE);
        if (pairs.isEmpty()) {
            values(node, false).forEach(val -> attributes.put("value", value(val, position)));
        } else {
            for (SyntaxNode pair : pairs) {
                SyntaxToken key = pair.token(TokenKind.WORD);
                if (key != null) {
                    values(pair, true).forEach(val -> attributes.put(key.text(), value(val, position)));
                }
            }
        }
        return attributes.isEmpty() ? Map.of() : Collections.unmodifiableMap(attributes);
    }
}

package io.github.pickleflow.gherkin.syntax.tag;

import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxElement;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Where a cursor is in a tag, for completion: on its name, where an attribute name goes, or on an attribute's value.
 * It reads the tree as written, so a tag still being typed ({@code @Retry(max}) has a context.
 *
 * @param tag       the {@link NodeKind#TAG} or innermost {@link NodeKind#OBJECT} node
 * @param name      the tag's name, without its {@code @}, or empty for an object literal
 * @param place     what the cursor is on
 * @param attribute the attribute whose value the cursor is on, for {@link Place#VALUE}; {@code null} otherwise
 * @param prefix    what is typed of the name, attribute name or value before the cursor
 * @param given     the attribute names the tag already gives
 * @since 0.1.0
 */
public record TagContext(SyntaxNode tag, String name, Place place, @Nullable String attribute, String prefix,
                         Set<String> given) {

    /** What the cursor is on. */
    public enum Place {
        /** The tag's name: complete {@code @Meta} tag names. */
        NAME,
        /** Where an attribute name, or a lone value, goes: complete the schema's attributes. */
        ATTRIBUTE_NAME,
        /** An attribute's value: complete its enum constants, {@code true}/{@code false} or {@code { ... }} objects. */
        VALUE
    }

    /**
     * @throws NullPointerException if a component but {@code attribute} is {@code null}
     */
    public TagContext {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(place, "place");
        Objects.requireNonNull(prefix, "prefix");
        // Set.of() when empty: TeaVM's Set.copyOf of an empty set fails on contains
        given = given.isEmpty() ? Set.of() : Set.copyOf(given);
    }

    /**
     * @param tree   a syntax tree
     * @param offset a cursor's offset in its text
     * @return where the cursor is in a tag or implicit object, or empty when it is in none or outside the text
     */
    public static Optional<TagContext> at(SyntaxTree tree, int offset) {
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        SyntaxNode container = innermostTagOrObject(tree, offset);
        if (container == null) {
            return Optional.empty();
        }
        SyntaxNode arguments;
        String name;
        TokenKind defaultPrevious;
        if (container.kind() == NodeKind.TAG) {
            SyntaxToken nameToken = Objects.requireNonNull(container.token(TokenKind.TAG),
                    "a tag node starts with its name");
            name = nameToken.text().substring(1);
            if (offset > nameToken.offset() && offset <= nameToken.end()) {
                return Optional.of(new TagContext(container, name, Place.NAME, null,
                        nameToken.text().substring(1, offset - nameToken.offset()), Set.of()));
            }
            arguments = container.node(NodeKind.ARGUMENTS);
            if (arguments == null || offset <= arguments.offset()) {
                return Optional.empty();
            }
            defaultPrevious = TokenKind.LPAREN;
        } else {
            if (offset <= container.offset()) {
                return Optional.empty();
            }
            name = "";
            arguments = container;
            defaultPrevious = TokenKind.LBRACE;
        }
        int nonSpace = offset - 1;
        String text = tree.text();
        while (nonSpace >= 0 && (text.charAt(nonSpace) == ' ' || text.charAt(nonSpace) == '\t')) {
            nonSpace--;
        }
        SyntaxToken atCursor = nonSpace >= 0 ? tree.tokenAt(nonSpace) : null;
        if (atCursor != null && atCursor.kind() == TokenKind.TAG) {
            return Optional.empty();
        }
        Set<String> given = new LinkedHashSet<>();
        for (SyntaxNode attribute : arguments.nodes(NodeKind.ATTRIBUTE)) {
            SyntaxToken key = attribute.token(TokenKind.WORD);
            if (key != null && attribute.token(TokenKind.EQUALS) != null) {
                given.add(key.text());
            }
        }
        List<SyntaxToken> tokens = significant(arguments, tree.text());
        int typed = -1;
        int before = -1;
        for (int i = 0; i < tokens.size(); i++) {
            SyntaxToken token = tokens.get(i);
            if (token.offset() < offset && offset <= token.end() && isTyped(token.kind())) {
                typed = i;
                before = i - 1;
            } else if (token.end() <= offset && typed < 0) {
                before = i;
            }
        }
        String prefix = typed >= 0 ? tokens.get(typed).text().substring(0, offset - tokens.get(typed).offset()) : "";
        TokenKind previous = before >= 0 ? tokens.get(before).kind() : defaultPrevious;
        if (previous == TokenKind.EQUALS && before > 0) {
            return Optional.of(new TagContext(container, name, Place.VALUE, tokens.get(before - 1).text(), prefix,
                    given));
        }
        if (previous == TokenKind.LBRACKET || (previous == TokenKind.COMMA && inList(arguments, offset))) {
            String attribute = listAttribute(arguments, offset);
            return Optional.of(new TagContext(container, name, Place.VALUE, attribute, prefix, given));
        }
        if (previous == TokenKind.LPAREN || previous == TokenKind.LBRACE || previous == TokenKind.COMMA) {
            return Optional.of(new TagContext(container, name, Place.ATTRIBUTE_NAME, null, prefix, given));
        }
        return Optional.empty();
    }

    /** The innermost tag or implicit object holding what is typed before the cursor, spaces on its line skipped. */
    private static @Nullable SyntaxNode innermostTagOrObject(SyntaxTree tree, int offset) {
        String text = tree.text();
        int at = offset - 1;
        while (at >= 0 && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at--;
        }
        if (at < 0 || text.charAt(at) == '\n' || text.charAt(at) == '\r') {
            return null;
        }
        List<SyntaxNode> path = tree.nodesAt(at);
        for (int i = path.size() - 1; i >= 0; i--) {
            NodeKind kind = path.get(i).kind();
            if (kind == NodeKind.TAG || kind == NodeKind.OBJECT) {
                return path.get(i);
            }
        }
        return null;
    }

    private static boolean isTyped(TokenKind kind) {
        return kind == TokenKind.WORD || kind == TokenKind.STRING || kind == TokenKind.NUMBER;
    }

    /** The tokens of the arguments/object, nested objects' left out. */
    private static List<SyntaxToken> significant(SyntaxNode node, String source) {
        List<SyntaxToken> tokens = new ArrayList<>();
        for (SyntaxElement child : node.children()) {
            switch (child) {
                case SyntaxToken token when !token.kind().isTrivia() -> tokens.add(token);
                case SyntaxToken token -> {
                    // whitespace and comments
                }
                case SyntaxNode inner when inner.kind() == NodeKind.OBJECT -> tokens.add(
                        new SyntaxToken(TokenKind.LBRACE, source, inner.offset(), inner.end()));
                case SyntaxNode inner -> tokens.addAll(significant(inner, source));
            }
        }
        return tokens;
    }

    private static boolean inList(SyntaxNode arguments, int offset) {
        return listAt(arguments, offset) != null;
    }

    private static @Nullable SyntaxNode listAt(SyntaxNode node, int offset) {
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == NodeKind.OBJECT) {
                continue;
            }
            boolean open = child.token(TokenKind.RBRACKET) == null;
            if (child.kind() == NodeKind.LIST && child.offset() < offset && (offset < child.end() || open)) {
                return child;
            }
            SyntaxNode inner = listAt(child, offset);
            if (inner != null) {
                return inner;
            }
        }
        return null;
    }

    /** The attribute a list at the cursor is the value of, {@code value} for a lone list. */
    private static String listAttribute(SyntaxNode arguments, int offset) {
        for (SyntaxNode attribute : arguments.nodes(NodeKind.ATTRIBUTE)) {
            SyntaxToken key = attribute.token(TokenKind.WORD);
            if (key != null && attribute.offset() < offset && listAt(attribute, offset) != null) {
                return key.text();
            }
        }
        return "value";
    }
}

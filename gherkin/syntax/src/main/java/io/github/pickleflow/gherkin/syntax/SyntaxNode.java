package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * A node of a {@link SyntaxTree}: a kind and the tokens and nodes it holds, in text order. Nodes are immutable and
 * compared by identity.
 *
 * @since 0.1.0
 */
public final class SyntaxNode implements SyntaxElement {

    static final SyntaxElement[] EMPTY = new SyntaxElement[0];

    private final NodeKind kind;
    private final SyntaxElement[] children;
    private final int offset;
    private final int end;

    /**
     * @param kind     what the node is
     * @param children its tokens and nodes, in text order and adjacent
     * @param offset   where the node is when it has no children
     */
    public SyntaxNode(NodeKind kind, List<? extends SyntaxElement> children, int offset) {
        this(Objects.requireNonNull(kind, "kind"), toArray(Objects.requireNonNull(children, "children")), offset);
    }

    SyntaxNode(NodeKind kind, SyntaxElement[] children, int offset) {
        this.kind = kind;
        this.children = children;
        this.offset = children.length == 0 ? offset : children[0].offset();
        this.end = children.length == 0 ? offset : children[children.length - 1].end();
    }

    private static SyntaxElement[] toArray(List<? extends SyntaxElement> children) {
        if (children.isEmpty()) {
            return EMPTY;
        }
        SyntaxElement[] array = new SyntaxElement[children.size()];
        int i = 0;
        for (SyntaxElement child : children) {
            array[i++] = Objects.requireNonNull(child, "child");
        }
        return array;
    }

    SyntaxElement[] rawChildren() {
        return children;
    }

    /**
     * @return what the node is
     */
    public NodeKind kind() {
        return kind;
    }

    /**
     * @return its tokens and nodes, in text order
     */
    public List<SyntaxElement> children() {
        return children.length == 0 ? List.of() : new ChildList(children);
    }

    @Override
    public int offset() {
        return offset;
    }

    @Override
    public int end() {
        return end;
    }

    @Override
    public String text() {
        StringBuilder text = new StringBuilder(end - offset);
        appendText(this, text);
        return text.toString();
    }

    /**
     * @return its child nodes, in text order
     */
    public List<SyntaxNode> nodes() {
        List<SyntaxNode> result = null;
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxNode node) {
                if (result == null) {
                    result = new ArrayList<>();
                }
                result.add(node);
            }
        }
        return result == null ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * @param kind a node kind
     * @return its child nodes of that kind, in text order
     */
    public List<SyntaxNode> nodes(NodeKind kind) {
        List<SyntaxNode> result = null;
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxNode node && node.kind == kind) {
                if (result == null) {
                    result = new ArrayList<>();
                }
                result.add(node);
            }
        }
        return result == null ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * @param kind a node kind
     * @return its first child node of that kind, or {@code null}
     */
    public @Nullable SyntaxNode node(NodeKind kind) {
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxNode node && node.kind == kind) {
                return node;
            }
        }
        return null;
    }

    /**
     * @param kind a token kind
     * @return its first child token of that kind (not looking into child nodes), or {@code null}
     */
    public @Nullable SyntaxToken token(TokenKind kind) {
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxToken token && token.kind() == kind) {
                return token;
            }
        }
        return null;
    }

    /**
     * @return its keyword: the first child token that is a header or step keyword, as an element or step starts with;
     *         {@code null} for any other node
     */
    public @Nullable SyntaxToken keyword() {
        for (SyntaxElement child : children) {
            if (child instanceof SyntaxToken token && (token.kind().isHeaderKeyword() || token.kind().isStepKeyword())) {
                return token;
            }
        }
        return null;
    }

    /**
     * @return every token under it, child nodes' included, in text order
     */
    public List<SyntaxToken> tokens() {
        List<SyntaxToken> tokens = new ArrayList<>();
        collect(this, tokens);
        return tokens;
    }

    private static void collect(SyntaxNode node, List<SyntaxToken> tokens) {
        for (SyntaxElement child : node.children) {
            switch (child) {
                case SyntaxToken token -> tokens.add(token);
                case SyntaxNode inner -> collect(inner, tokens);
            }
        }
    }

    private static void appendText(SyntaxNode node, StringBuilder text) {
        for (SyntaxElement child : node.children) {
            switch (child) {
                case SyntaxToken token -> token.appendTo(text);
                case SyntaxNode inner -> appendText(inner, text);
            }
        }
    }

    /**
     * @return the kind and range, such as {@code STEP@12..30}
     */
    @Override
    public String toString() {
        return kind + "@" + offset + ".." + end;
    }

    private static final class ChildList extends AbstractList<SyntaxElement> implements RandomAccess {

        private final SyntaxElement[] elements;

        private ChildList(SyntaxElement[] elements) {
            this.elements = elements;
        }

        @Override
        public SyntaxElement get(int index) {
            Objects.checkIndex(index, elements.length);
            return elements[index];
        }

        @Override
        public int size() {
            return elements.length;
        }
    }
}

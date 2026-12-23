package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * A text read by {@link GherkinSyntaxParser}: its {@link NodeKind#FILE} node, which holds every character of it, the
 * problems found, and line and column positions.
 *
 * <p>Lines and columns are 1-based; a column counts characters, a tab as one, and a byte order mark at the start of
 * the text is not counted.</p>
 *
 * @since 0.1.0
 */
public final class SyntaxTree {

    private record Header(GherkinDialect dialect, boolean extended) {}

    private final String text;
    private final SyntaxNode root;
    private final List<Diagnostic> errors;
    private final IdentityHashMap<SyntaxNode, Header> features;
    private final int[] lineStarts;
    private final Map<Object, Object> analyses = new ConcurrentHashMap<>();

    SyntaxTree(String text, SyntaxNode root, List<Diagnostic> errors, IdentityHashMap<SyntaxNode, GherkinDialect> dialects,
               IdentityHashMap<SyntaxNode, Boolean> extended) {
        this.text = text;
        this.root = root;
        this.errors = List.copyOf(errors);
        this.features = new IdentityHashMap<>();
        dialects.forEach((node, dialect) -> features.put(node, new Header(dialect, extended.getOrDefault(node, false))));
        this.lineStarts = lineStarts(text);
    }

    /**
     * Keeps what an analyser computes of this tree with the tree, so it goes when the tree goes, on every host, with
     * no weak reference.
     *
     * @param owner    the analyser, a key of its own
     * @param computed computes the analyser's state for this tree, once
     * @return the state
     */
    @SuppressWarnings("unchecked")
    <T> T analysis(Object owner, Supplier<T> computed) {
        return (T) analyses.computeIfAbsent(owner, key -> computed.get());
    }

    /**
     * @return the text read
     */
    public String text() {
        return text;
    }

    /**
     * @return the {@link NodeKind#FILE} node, whose tokens joined are the text
     */
    public SyntaxNode root() {
        return root;
    }

    /**
     * @return the syntax problems found, in text order; empty when the text is valid
     */
    public List<Diagnostic> errors() {
        return errors;
    }

    /**
     * @param feature a {@link NodeKind#FEATURE} node of this tree
     * @return the dialect its keywords are in, chosen by {@code # language:} before it
     * @throws IllegalArgumentException if the node is not a feature of this tree
     */
    public GherkinDialect dialect(SyntaxNode feature) {
        return header(feature).dialect();
    }

    /**
     * @param feature a {@link NodeKind#FEATURE} node of this tree
     * @return whether it is in Extended Gherkin, chosen by {@code # extended:} before it
     * @throws IllegalArgumentException if the node is not a feature of this tree
     */
    public boolean extended(SyntaxNode feature) {
        return header(feature).extended();
    }

    /**
     * @return the number of lines, counting the empty one after a final line break
     */
    public int lineCount() {
        return lineStarts.length;
    }

    /**
     * @param offset an offset in the text, or its length
     * @return the 1-based line of the character at {@code offset}
     * @throws IndexOutOfBoundsException if {@code offset} is outside the text
     */
    public int line(int offset) {
        checkOffset(offset);
        int low = 0;
        int high = lineStarts.length - 1;
        while (low < high) {
            int middle = (low + high + 1) >>> 1;
            if (lineStarts[middle] <= offset) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low + 1;
    }

    /**
     * @param offset an offset in the text, or its length
     * @return the 1-based column of the character at {@code offset}
     * @throws IndexOutOfBoundsException if {@code offset} is outside the text
     */
    public int column(int offset) {
        return Math.max(1, offset - lineStart(line(offset)) + 1);
    }

    /**
     * @param line a 1-based line
     * @return the offset of its first character
     * @throws IndexOutOfBoundsException if the text has no such line
     */
    public int lineStart(int line) {
        if (line < 1 || line > lineStarts.length) {
            throw new IndexOutOfBoundsException("Line " + line + " is not in the text, which has lines 1 to "
                    + lineStarts.length);
        }
        return lineStarts[line - 1];
    }

    /**
     * @param line a 1-based line
     * @return its characters, without the line break
     * @throws IndexOutOfBoundsException if the text has no such line
     */
    public String lineText(int line) {
        int start = lineStart(line);
        int end = start;
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r') {
            end++;
        }
        return text.substring(start, end);
    }

    /**
     * @param offset an offset in the text, or its length
     * @return the token whose range holds {@code offset}, or, at the text's end, its last token; {@code null} for an
     *         empty text or an offset outside the text
     */
    public @Nullable SyntaxToken tokenAt(int offset) {
        if (offset < 0 || offset > text.length()) {
            return null;
        }
        SyntaxNode node = root;
        while (true) {
            SyntaxElement found = childAt(node, offset);
            switch (found) {
                case null -> {
                    return null;
                }
                case SyntaxToken token -> {
                    return token;
                }
                case SyntaxNode inner -> node = inner;
            }
        }
    }

    /**
     * Where an offset is in the structure, such as the step and scenario a cursor is in.
     *
     * @param offset an offset in the text, or its length
     * @return the nodes whose range holds {@code offset} (at the text's end, those ending there), from the file to
     *         the innermost; none for an offset outside the text
     */
    public List<SyntaxNode> nodesAt(int offset) {
        if (offset < 0 || offset > text.length()) {
            return List.of();
        }
        List<SyntaxNode> path = new ArrayList<>();
        path.add(root);
        SyntaxNode node = root;
        while (childAt(node, offset) instanceof SyntaxNode inner) {
            path.add(inner);
            node = inner;
        }
        return List.copyOf(path);
    }

    private void checkOffset(int offset) {
        if (offset < 0 || offset > text.length()) {
            throw new IndexOutOfBoundsException("Offset " + offset + " is not in the text, which runs from 0 to "
                    + text.length());
        }
    }

    private @Nullable SyntaxElement childAt(SyntaxNode node, int offset) {
        SyntaxElement[] children = node.rawChildren();
        int low = 0;
        int high = children.length - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            SyntaxElement child = children[mid];
            if (offset < child.offset()) {
                high = mid - 1;
            } else if (offset >= child.end()) {
                low = mid + 1;
            } else {
                return child;
            }
        }
        if (offset == text.length() && children.length > 0) {
            SyntaxElement last = children[children.length - 1];
            return last.end() == offset ? last : null;
        }
        return null;
    }

    private Header header(SyntaxNode feature) {
        Header header = features.get(feature);
        if (header == null) {
            throw new IllegalArgumentException(feature + " is not a feature of this tree");
        }
        return header;
    }

    private static int[] lineStarts(String text) {
        int len = text.length();
        int[] starts = new int[Math.max(16, len / 32 + 1)];
        int size = 0;
        starts[size++] = len > 0 && text.charAt(0) == '\uFEFF' ? 1 : 0;
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') {
                    i++;
                }
                if (size == starts.length) {
                    starts = Arrays.copyOf(starts, starts.length * 2);
                }
                starts[size++] = i + 1;
            }
        }
        return size == starts.length ? starts : Arrays.copyOf(starts, size);
    }
}

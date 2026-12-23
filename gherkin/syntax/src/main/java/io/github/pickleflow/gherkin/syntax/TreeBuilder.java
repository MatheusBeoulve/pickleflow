package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Default {@link TreeSink} implementation producing a {@link SyntaxTree}.
 */
final class TreeBuilder implements TreeSink {

    private SyntaxElement[] elements = new SyntaxElement[64];
    private int elemSize;

    private NodeKind[] frameKind = new NodeKind[16];
    private int[] frameStart = new int[16];
    private int depth;

    private int position;
    private @Nullable SyntaxNode root;
    private @Nullable GherkinDialect pendingFeatureDialect;
    private boolean pendingFeatureExtended;
    private final IdentityHashMap<SyntaxNode, GherkinDialect> featureDialects = new IdentityHashMap<>();
    private final IdentityHashMap<SyntaxNode, Boolean> featureExtended = new IdentityHashMap<>();
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    TreeBuilder() {}

    @Override
    public void open(NodeKind kind) {
        if (root != null) {
            throw new IllegalStateException("The tree is finished");
        }
        pushFrame(kind, elemSize);
    }

    @Override
    public int mark() {
        if (depth == 0) {
            throw new IllegalStateException("No node is open");
        }
        return elemSize;
    }

    @Override
    public void openAt(int mark, NodeKind kind) {
        if (depth == 0 || mark < frameStart[depth - 1] || mark > elemSize) {
            throw new IllegalStateException("Invalid tree mark: " + mark);
        }
        pushFrame(kind, mark);
    }

    @Override
    public void drop(int mark) {
        if (depth == 0 || mark < frameStart[depth - 1] || mark > elemSize) {
            throw new IllegalStateException("Invalid tree mark: " + mark);
        }
    }

    @Override
    public void close() {
        if (depth == 0) {
            throw new IllegalStateException("The tree is finished");
        }
        depth--;
        NodeKind kind = frameKind[depth];
        int start = frameStart[depth];
        SyntaxElement[] children = slice(start);
        elemSize = start;
        int emptyOffset = depth == 0 ? 0 : position;
        SyntaxNode node = new SyntaxNode(kind, children, emptyOffset);
        GherkinDialect dialect = pendingFeatureDialect;
        if (kind == NodeKind.FEATURE && dialect != null) {
            featureDialects.put(node, dialect);
            featureExtended.put(node, pendingFeatureExtended);
            pendingFeatureDialect = null;
            pendingFeatureExtended = false;
        }
        if (depth == 0) {
            root = node;
        } else {
            appendElement(node);
        }
    }

    @Override
    public void token(SyntaxToken token) {
        if (depth == 0) {
            throw new IllegalStateException("No node is open");
        }
        appendElement(token);
        position = token.end();
    }

    @Override
    public void featureHeader(GherkinDialect dialect, boolean extended) {
        pendingFeatureDialect = dialect;
        pendingFeatureExtended = extended;
    }

    @Override
    public void diagnostic(Diagnostic diagnostic) {
        diagnostics.add(diagnostic);
    }

    SyntaxTree build(String text) {
        SyntaxNode built = root;
        if (built == null || depth != 0) {
            throw new IllegalStateException("The tree is not finished");
        }
        return new SyntaxTree(text, built, diagnostics, featureDialects, featureExtended);
    }

    private void pushFrame(NodeKind kind, int start) {
        if (depth == frameKind.length) {
            int newCap = frameKind.length * 2;
            NodeKind[] grownKind = new NodeKind[newCap];
            System.arraycopy(frameKind, 0, grownKind, 0, depth);
            frameKind = grownKind;
            frameStart = Arrays.copyOf(frameStart, newCap);
        }
        frameKind[depth] = kind;
        frameStart[depth] = start;
        depth++;
    }

    private void appendElement(SyntaxElement element) {
        ensureElements(elemSize + 1);
        elements[elemSize++] = element;
    }

    private void ensureElements(int needed) {
        if (needed > elements.length) {
            int newCap = Math.max(needed, elements.length * 2);
            SyntaxElement[] grown = new SyntaxElement[newCap];
            System.arraycopy(elements, 0, grown, 0, elemSize);
            elements = grown;
        }
    }

    private SyntaxElement[] slice(int start) {
        int count = elemSize - start;
        if (count == 0) {
            return SyntaxNode.EMPTY;
        }
        SyntaxElement[] children = new SyntaxElement[count];
        System.arraycopy(elements, start, children, 0, count);
        return children;
    }
}

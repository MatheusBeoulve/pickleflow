package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The structure of a tree as editors show it: what folds ({@link #folds}), the outline of features, rules, scenarios
 * and Examples with their tags ({@link #symbols}), and what can be run from a line ({@link #runTargets}). Elements
 * inside error nodes count too, so a broken text keeps its outline.
 *
 * @since 0.1.0
 */
public final class DocumentOutline {

    /**
     * A region that folds: a feature, rule, background, scenario, Examples, table, DocString, description or tag block
     * spanning several lines.
     *
     * @param kind   what folds
     * @param offset where it starts: a header's keyword, or else the node's start
     * @param end    where it ends, trailing whitespace excluded
     */
    public record Fold(NodeKind kind, int offset, int end) {}

    /**
     * An element of the outline.
     *
     * @param kind       {@link NodeKind#FEATURE}, {@code RULE}, {@code BACKGROUND}, {@code SCENARIO}, {@code EXAMPLES}
     *                   or {@code TAG}
     * @param keyword    its keyword as written ({@code Scenario Outline}), or its {@code @name} for a tag
     * @param name       its name, empty when it has none (a tag's is its {@code @name})
     * @param offset     where it starts, its tags included
     * @param end        where it ends
     * @param nameOffset where the part to select starts: its name, or its keyword when it has none
     * @param nameEnd    where that part ends
     * @param children   its tags (a tag's nested tags), then the elements it holds
     */
    public record Symbol(NodeKind kind, String keyword, String name, int offset, int end, int nameOffset, int nameEnd,
                         List<Symbol> children) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Symbol {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(keyword, "keyword");
            Objects.requireNonNull(name, "name");
            children = List.copyOf(children);
        }
    }

    /**
     * Something that can be run from its line: a feature, rule, scenario (an outline runs all its rows), Examples (its
     * rows) or one Examples row.
     *
     * @param kind   {@link NodeKind#FEATURE}, {@code RULE}, {@code SCENARIO}, {@code EXAMPLES} or {@code ROW}
     * @param name   its name; a row's text
     * @param line   the 1-based line it is run from: its header's, or the row's
     * @param offset where it starts
     * @param end    where it ends
     */
    public record RunTarget(NodeKind kind, String name, int line, int offset, int end) {}

    private DocumentOutline() {}

    /**
     * @param tree a syntax tree
     * @return its regions that span several lines, in text order
     */
    public static List<Fold> folds(SyntaxTree tree) {
        List<Fold> folds = new ArrayList<>();
        folds(tree, tree.root(), folds);
        return folds;
    }

    /**
     * @param tree a syntax tree
     * @return its features, those inside error nodes included, as outline elements
     */
    public static List<Symbol> symbols(SyntaxTree tree) {
        List<Symbol> symbols = new ArrayList<>();
        symbols(tree.root(), symbols);
        return symbols;
    }

    /**
     * @param tree a syntax tree
     * @return what can be run from its lines, in text order
     */
    public static List<RunTarget> runTargets(SyntaxTree tree) {
        List<RunTarget> targets = new ArrayList<>();
        runTargets(tree, tree.root(), targets);
        return targets;
    }

    /**
     * @param tree a syntax tree
     * @param line a 1-based line
     * @return what runs from the line: the element or row on it, else the innermost element holding it; empty for no
     *         line of the text
     */
    public static Optional<RunTarget> runTargetAt(SyntaxTree tree, int line) {
        RunTarget holding = null;
        for (RunTarget target : runTargets(tree)) {
            if (target.line() == line) {
                return Optional.of(target);
            }
            if (tree.line(target.offset()) <= line && line <= tree.line(target.end()) && target.kind() != NodeKind.ROW) {
                holding = target;
            }
        }
        return Optional.ofNullable(holding);
    }

    private static void folds(SyntaxTree tree, SyntaxNode node, List<Fold> folds) {
        NodeKind kind = node.kind();
        int start = foldStart(node);
        int end = trimTrailingWhitespace(tree.text(), start, node.end());
        boolean foldable = isFoldable(kind);
        if (!descendsForFolds(kind)) {
            if (foldable && start < end && tree.line(start) < tree.line(end)) {
                folds.add(new Fold(kind, start, end));
            }
            return;
        }
        SyntaxElement[] children = node.rawChildren();
        int i = 0;
        if (foldable) {
            // Leading tags precede a header's keyword in text order.
            for (; i < children.length && children[i].offset() < start; i++) {
                if (children[i] instanceof SyntaxNode inner) {
                    folds(tree, inner, folds);
                }
            }
            if (start < end && tree.line(start) < tree.line(end)) {
                folds.add(new Fold(kind, start, end));
            }
        }
        for (; i < children.length; i++) {
            if (children[i] instanceof SyntaxNode inner) {
                folds(tree, inner, folds);
            }
        }
    }

    private static int foldStart(SyntaxNode node) {
        if (isHeader(node.kind())) {
            SyntaxToken keyword = node.keyword();
            if (keyword != null) {
                return keyword.offset();
            }
        }
        return node.offset();
    }

    private static boolean isHeader(NodeKind kind) {
        return switch (kind) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> true;
            default -> false;
        };
    }

    private static boolean isFoldable(NodeKind kind) {
        return switch (kind) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES, DATA_TABLE, DOC_STRING, DESCRIPTION, TAGS -> true;
            default -> false;
        };
    }

    private static boolean descendsForFolds(NodeKind kind) {
        return switch (kind) {
            case DATA_TABLE, DOC_STRING, DESCRIPTION, TAGS -> false;
            default -> true;
        };
    }

    private static int trimTrailingWhitespace(String text, int start, int end) {
        int at = Math.min(end, text.length());
        while (at > start && Character.isWhitespace(text.charAt(at - 1))) {
            at--;
        }
        return at;
    }

    private static void symbols(SyntaxNode node, List<Symbol> symbols) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> symbols.add(element(inner));
                case ERROR -> symbols(inner, symbols);
                default -> {
                    // no outline element
                }
            }
        }
    }

    private static Symbol element(SyntaxNode element) {
        SyntaxToken keyword = keyword(element);
        SyntaxToken name = element.token(TokenKind.NAME);
        SyntaxToken selected = name != null ? name : keyword;
        List<Symbol> children = new ArrayList<>();
        for (SyntaxElement child : element.rawChildren()) {
            if (child instanceof SyntaxNode block && block.kind() == NodeKind.TAGS) {
                for (SyntaxElement blockChild : block.rawChildren()) {
                    if (blockChild instanceof SyntaxNode tag && tag.kind() == NodeKind.TAG) {
                        children.add(tag(tag));
                    }
                }
            }
        }
        symbols(element, children);
        return new Symbol(element.kind(), keyword.text(), name != null ? name.text() : "", element.offset(),
                element.end(), selected.offset(), selected.end(), children);
    }

    private static Symbol tag(SyntaxNode tag) {
        SyntaxToken name = Objects.requireNonNull(tag.token(TokenKind.TAG), "a tag node starts with its name");
        List<Symbol> nested = new ArrayList<>();
        collectNested(tag, nested);
        return new Symbol(NodeKind.TAG, name.text(), name.text(), tag.offset(), tag.end(), name.offset(), name.end(),
                nested);
    }

    private static void collectNested(SyntaxNode node, List<Symbol> nested) {
        for (SyntaxElement child : node.rawChildren()) {
            if (child instanceof SyntaxNode inner) {
                if (inner.kind() == NodeKind.TAG) {
                    nested.add(tag(inner));
                } else {
                    collectNested(inner, nested);
                }
            }
        }
    }

    private static void runTargets(SyntaxTree tree, SyntaxNode node, List<RunTarget> targets) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FEATURE, RULE, SCENARIO, EXAMPLES -> {
                    SyntaxToken keyword = keyword(inner);
                    SyntaxToken name = inner.token(TokenKind.NAME);
                    targets.add(new RunTarget(inner.kind(), name != null ? name.text() : "", tree.line(keyword.offset()),
                            inner.offset(), inner.end()));
                    if (inner.kind() == NodeKind.EXAMPLES) {
                        rows(tree, inner, targets);
                    } else {
                        runTargets(tree, inner, targets);
                    }
                }
                case ERROR -> runTargets(tree, inner, targets);
                default -> {
                    // runs nothing
                }
            }
        }
    }

    /** An Examples table's rows after its header. */
    private static void rows(SyntaxTree tree, SyntaxNode examples, List<RunTarget> targets) {
        SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
        if (table == null) {
            return;
        }
        boolean header = true;
        for (SyntaxElement child : table.rawChildren()) {
            if (child instanceof SyntaxNode row && row.kind() == NodeKind.ROW) {
                if (header) {
                    header = false;
                    continue;
                }
                targets.add(new RunTarget(NodeKind.ROW, row.text(), tree.line(row.offset()), row.offset(), row.end()));
            }
        }
    }

    private static SyntaxToken keyword(SyntaxNode element) {
        return Objects.requireNonNull(element.keyword(), "an element starts with its keyword");
    }
}

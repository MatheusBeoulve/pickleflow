package io.pickleflow.gherkin.syntax;

import java.util.List;

/**
 * How deep each line of Gherkin is, in indentation levels: a feature at 0, its backgrounds, scenarios and rules at 1
 * (a rule's at 2), steps one deeper than what holds them, and a step's table or DocString one deeper than the step.
 * Editors multiply a level by their indent size; what follows a line is where a new line typed after it goes.
 *
 * @since 0.1.0
 */
public final class Indentation {

    private Indentation() {}

    /**
     * @param tree a syntax tree
     * @param line a 1-based line
     * @return the level the line's content belongs at; {@code 0} for a line holding nothing, or no line of the text
     */
    public static int of(SyntaxTree tree, int line) {
        if (line < 1 || line > tree.lineCount()) {
            return 0;
        }
        int offset = firstContentOffset(tree, line);
        if (offset < 0) {
            return 0;
        }
        List<SyntaxNode> path = tree.nodesAt(offset);
        int ownerIndex = ownerIndex(path);
        return ownerIndex < 0 ? 0 : level(path, ownerIndex);
    }

    /**
     * @param tree a syntax tree
     * @param line a 1-based line
     * @return the level a new line typed after it belongs at: inside what the line opens, else beside it; {@code 0}
     *         for no line of the text
     */
    public static int after(SyntaxTree tree, int line) {
        if (line < 1 || line > tree.lineCount()) {
            return 0;
        }
        int offset = firstContentOffset(tree, line);
        if (offset < 0) {
            return 0;
        }
        List<SyntaxNode> path = tree.nodesAt(offset);
        int ownerIndex = ownerIndex(path);
        if (ownerIndex < 0) {
            return 0;
        }
        SyntaxNode owner = path.get(ownerIndex);
        int level = level(path, ownerIndex);
        return switch (owner.kind()) {
            case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES -> level + 1;
            case DOC_STRING -> closes(tree, owner, line) ? level - 1 : level;
            default -> level;
        };
    }

    private static int firstContentOffset(SyntaxTree tree, int line) {
        String text = tree.text();
        int at = tree.lineStart(line);
        int len = text.length();
        while (at < len) {
            char c = text.charAt(at);
            if (c == '\n' || c == '\r') {
                return -1;
            }
            if (c != ' ' && c != '\t' && !Character.isWhitespace(c)) {
                return at;
            }
            at++;
        }
        return -1;
    }

    /** Index of the innermost element, step, row, DocString, description or tag block in {@code path}, or {@code -1}. */
    private static int ownerIndex(List<SyntaxNode> path) {
        for (int i = path.size() - 1; i >= 0; i--) {
            switch (path.get(i).kind()) {
                case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES, STEP, ROW, DOC_STRING, DESCRIPTION, TAGS -> {
                    return i;
                }
                default -> {
                    // look further out
                }
            }
        }
        return -1;
    }

    /**
     * The level of {@code path.get(ownerIndex)}: how many features, rules, backgrounds, scenarios, Examples and steps
     * hold it; a tag block sits at the level of the element it tags.
     */
    private static int level(List<SyntaxNode> path, int ownerIndex) {
        int level = 0;
        for (int i = 0; i < ownerIndex; i++) {
            switch (path.get(i).kind()) {
                case FEATURE, RULE, BACKGROUND, SCENARIO, EXAMPLES, STEP -> level++;
                default -> {
                    // no level
                }
            }
        }
        return path.get(ownerIndex).kind() == NodeKind.TAGS ? Math.max(0, level - 1) : level;
    }

    /** Whether the line is the DocString's closing fence, after which the step's level resumes. */
    private static boolean closes(SyntaxTree tree, SyntaxNode docString, int line) {
        SyntaxElement[] children = docString.rawChildren();
        for (int i = children.length - 1; i >= 0; i--) {
            if (children[i] instanceof SyntaxToken token && token.kind() == TokenKind.DOCSTRING_FENCE) {
                return tree.line(token.offset()) == line && tree.line(docString.offset()) != line;
            }
        }
        return false;
    }
}

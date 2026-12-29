package io.github.pickleflow.gherkin.syntax;

import org.jspecify.annotations.Nullable;

import java.util.List;

/** What the fixes share: finding a tag's node and its parts, and the text edits that keep lines and spaces tidy. */
final class FixEdits {

    private FixEdits() {}

    static @Nullable SyntaxNode findTagNode(SyntaxTree tree, Diagnostic diagnostic) {
        if (diagnostic.offset() >= tree.text().length()) {
            return null;
        }
        List<SyntaxNode> path = tree.nodesAt(diagnostic.offset());
        for (int i = path.size() - 1; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.TAG && node.offset() == diagnostic.offset()
                    && node.end() == diagnostic.end()) {
                return node;
            }
        }
        return null;
    }

    static @Nullable SyntaxNode findEnclosing(SyntaxTree tree, int offset, NodeKind kind) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(offset, tree.text().length()));
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).kind() == kind) {
                return path.get(i);
            }
        }
        return null;
    }

    static String resolvedTagName(Diagnostic diagnostic, SyntaxNode tagNode) {
        String fromDiag = diagnostic.arguments().get("tag");
        if (fromDiag != null && !fromDiag.isEmpty()) {
            return fromDiag;
        }
        SyntaxToken token = tagNode.token(TokenKind.TAG);
        if (token != null && token.length() > 1) {
            return token.text().substring(1);
        }
        return "";
    }

    static @Nullable SyntaxElement positionalValue(SyntaxNode arguments) {
        for (SyntaxElement child : arguments.rawChildren()) {
            if (child instanceof SyntaxNode) {
                return child;
            }
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()
                    && token.kind() != TokenKind.LPAREN && token.kind() != TokenKind.RPAREN
                    && token.kind() != TokenKind.COMMA) {
                return child;
            }
        }
        return null;
    }

    static @Nullable SyntaxToken lastSignificantToken(SyntaxNode node) {
        SyntaxElement[] children = node.rawChildren();
        for (int i = children.length - 1; i >= 0; i--) {
            SyntaxElement child = children[i];
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()) {
                return token;
            }
            if (child instanceof SyntaxNode inner) {
                SyntaxToken nested = lastSignificantToken(inner);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    static TextEdit removeSpanCleanly(SyntaxTree tree, int start, int end) {
        String text = tree.text();
        int startLine = tree.line(start);
        int endLine = tree.line(Math.max(start, end - 1));
        int startLineOffset = tree.lineStart(startLine);
        int endLineEnd = lineEndOffset(text, tree.lineStart(endLine));
        boolean nothingBefore = onlyHorizontalSpace(text, startLineOffset, start);
        boolean nothingAfter = onlyHorizontalSpace(text, end, endLineEnd);
        if (nothingBefore && nothingAfter) {
            return TextEdit.delete(startLineOffset, afterLineBreak(text, endLineEnd));
        }
        if (!nothingBefore) {
            int at = start - 1;
            while (at >= startLineOffset && isHorizontalSpace(text.charAt(at))) {
                at--;
            }
            return TextEdit.delete(at + 1, end);
        }
        int nextNonSpace = skipHorizontalSpace(text, end, endLineEnd);
        return TextEdit.delete(start, nextNonSpace);
    }

    static boolean onlyHorizontalSpace(String text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!isHorizontalSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    static int skipHorizontalSpace(String text, int from, int limit) {
        int at = from;
        while (at < limit && isHorizontalSpace(text.charAt(at))) {
            at++;
        }
        return at;
    }

    private static boolean isHorizontalSpace(char c) {
        return c == ' ' || c == '\t';
    }

    static int lineEndOffset(String text, int lineStart) {
        int at = lineStart;
        while (at < text.length() && text.charAt(at) != '\n' && text.charAt(at) != '\r') {
            at++;
        }
        return at;
    }

    static int afterLineBreak(String text, int lineEnd) {
        if (lineEnd >= text.length()) {
            return text.length();
        }
        if (text.charAt(lineEnd) == '\r' && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd + 1;
    }

    static String detectEol(String text) {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\r') {
                return i + 1 < len && text.charAt(i + 1) == '\n' ? "\r\n" : "\r";
            }
            if (c == '\n') {
                return "\n";
            }
        }
        return "\n";
    }
}

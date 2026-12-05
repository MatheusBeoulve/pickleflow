package io.pickleflow.editor.lsp;

import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import org.eclipse.lsp4j.Location;
import org.eclipse.lsp4j.Position;
import org.eclipse.lsp4j.Range;

import java.util.Objects;

/** Converts between UTF-16 {@link SyntaxTree} offsets and 0-based LSP {@link Position}s and {@link Range}s. */
final class LspPositions {

    private LspPositions() {}

    static Position position(SyntaxTree tree, int offset) {
        int clamped = Math.max(0, Math.min(offset, tree.text().length()));
        return new Position(tree.line(clamped) - 1, tree.column(clamped) - 1);
    }

    static Range range(SyntaxTree tree, int offset, int end) {
        return new Range(position(tree, offset), position(tree, Math.max(offset, end)));
    }

    static int offset(SyntaxTree tree, Position position) {
        Objects.requireNonNull(position, "position");
        int lineCount = tree.lineCount();
        if (lineCount == 0) {
            return 0;
        }
        int oneBasedLine = Math.max(1, Math.min(position.getLine() + 1, lineCount));
        int lineStart = tree.lineStart(oneBasedLine);
        int lineEnd = lineStart + tree.lineText(oneBasedLine).length();
        int col = Math.max(0, position.getCharacter());
        return Math.min(lineStart + col, lineEnd);
    }

    static Location location(SourceLocation source) {
        Position pos = new Position(source.line() - 1, source.column() - 1);
        return new Location(source.uri().toString(), new Range(pos, pos));
    }
}

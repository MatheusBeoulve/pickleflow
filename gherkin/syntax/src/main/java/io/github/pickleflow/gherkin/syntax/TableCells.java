package io.github.pickleflow.gherkin.syntax;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The values of a table row's cells: the text between its pipes, escapes ({@code \|}, {@code \\}, {@code \n},
 * {@code \r}) read, then trimmed.
 *
 * @since 0.1.0
 */
public final class TableCells {

    private TableCells() {}

    /**
     * @param tree a syntax tree
     * @param row  one of its {@link NodeKind#ROW} nodes
     * @return the values of its cells, in order; a row never closed with {@code |} lacks its last cell
     */
    public static List<String> of(SyntaxTree tree, SyntaxNode row) {
        String text = tree.text();
        List<String> cells = null;
        int prevEnd = -1;
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.PIPE) {
                if (prevEnd >= 0) {
                    if (cells == null) {
                        cells = new ArrayList<>();
                    }
                    cells.add(readCell(text, prevEnd, token.offset()));
                }
                prevEnd = token.end();
            }
        }
        return cells == null ? List.of() : Collections.unmodifiableList(cells);
    }

    private static String readCell(String text, int start, int end) {
        boolean escaped = false;
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == '\\') {
                escaped = true;
                break;
            }
        }
        if (!escaped) {
            return text.substring(start, end).strip();
        }
        StringBuilder cell = new StringBuilder(end - start);
        for (int at = start; at < end; at++) {
            char c = text.charAt(at);
            if (c == '\\' && at + 1 < end) {
                char next = text.charAt(++at);
                switch (next) {
                    case '|' -> cell.append('|');
                    case '\\' -> cell.append('\\');
                    case 'n' -> cell.append('\n');
                    case 'r' -> cell.append('\r');
                    default -> cell.append('\\').append(next);
                }
            } else {
                cell.append(c);
            }
        }
        return cell.toString().strip();
    }
}

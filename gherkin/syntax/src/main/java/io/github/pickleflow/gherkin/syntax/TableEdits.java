package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Surgical editor operations on Gherkin {@link NodeKind#DATA_TABLE} and {@code Examples} tables, plus converting a
 * {@link NodeKind#SCENARIO} to a Scenario Outline.
 *
 * @since 0.1.0
 */
public final class TableEdits {

    /**
     * One editable cell location within a table.
     *
     * @param row    0-based row index within the table
     * @param column 0-based column index within the row
     * @param offset 0-based UTF-16 start offset of the cell's text (or insertion point when empty)
     * @param end    0-based UTF-16 end offset of the cell's text
     */
    public record CellPosition(int row, int column, int offset, int end) {

        /**
         * @throws IllegalArgumentException if indices or range are invalid
         */
        public CellPosition {
            if (row < 0 || column < 0 || offset < 0 || end < offset) {
                throw new IllegalArgumentException(
                        "Invalid cell position (" + row + "," + column + ") " + offset + ".." + end);
            }
        }
    }

    private TableEdits() {}

    /**
     * Returns the {@link NodeKind#DATA_TABLE} node containing {@code offset}, if any.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset in {@code tree.text()}
     * @return the innermost table at {@code offset}
     */
    public static Optional<SyntaxNode> tableAt(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        for (int at : candidateOffsets(offset)) {
            List<SyntaxNode> nodes = tree.nodesAt(at);
            for (int i = nodes.size() - 1; i >= 0; i--) {
                SyntaxNode node = nodes.get(i);
                if (node.kind() == NodeKind.DATA_TABLE) {
                    return Optional.of(node);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Formats only the table at {@code offset}, keeping its leading indentation and line separator.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a table
     * @return a single {@link TextEdit} replacing the table lines, or empty when no closed-row table is at {@code offset}
     */
    public static Optional<TextEdit> formatTableAt(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        Optional<SyntaxNode> maybeTable = tableAt(tree, offset);
        if (maybeTable.isEmpty()) {
            return Optional.empty();
        }
        SyntaxNode table = maybeTable.get();
        List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        List<List<String>> escapedRows = new ArrayList<>(rows.size());
        for (SyntaxNode row : rows) {
            List<String> cells = closedRawCells(tree.text(), row);
            if (cells == null) {
                return Optional.empty();
            }
            escapedRows.add(cells);
        }
        String text = tree.text();
        String eol = GherkinFormatter.Options.preservingLineSeparator(text).lineSeparator();
        SyntaxNode firstRow = rows.get(0);
        SyntaxNode lastRow = rows.get(rows.size() - 1);
        int replaceStart = tree.lineStart(tree.line(firstRow.offset()));
        String margin = horizontalMargin(text, replaceStart, firstRow.offset());
        int lastRowLineEnd = lineEndWithoutNewline(text, lastRow);
        String formatted = formatTablePreservingComments(table, rows, escapedRows, margin, eol);
        return Optional.of(TextEdit.replace(replaceStart, lastRowLineEnd, formatted));
    }

    /**
     * Returns the next editable cell after {@code offset} within the same table.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a table
     * @return the next cell position, or empty if at or past the last cell or outside a table
     */
    public static Optional<CellPosition> nextCell(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        Optional<SyntaxNode> maybeTable = tableAt(tree, offset);
        if (maybeTable.isEmpty()) {
            return Optional.empty();
        }
        List<CellPosition> cells = allCellPositions(tree, maybeTable.get());
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        for (int i = 0; i < cells.size(); i++) {
            CellPosition cell = cells.get(i);
            if (offset < cell.offset()) {
                return Optional.of(cell);
            }
            if (offset <= cell.end()) {
                return i + 1 < cells.size() ? Optional.of(cells.get(i + 1)) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the previous editable cell before {@code offset} within the same table.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a table
     * @return the previous cell position, or empty if at or before the first cell or outside a table
     */
    public static Optional<CellPosition> previousCell(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        Optional<SyntaxNode> maybeTable = tableAt(tree, offset);
        if (maybeTable.isEmpty()) {
            return Optional.empty();
        }
        List<CellPosition> cells = allCellPositions(tree, maybeTable.get());
        if (cells.isEmpty()) {
            return Optional.empty();
        }
        for (int i = cells.size() - 1; i >= 0; i--) {
            CellPosition cell = cells.get(i);
            if (offset > cell.end()) {
                return Optional.of(cell);
            }
            if (offset >= cell.offset()) {
                return i > 0 ? Optional.of(cells.get(i - 1)) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * Returns an insertion edit adding a blank row matching the table's column count after the row at {@code offset}.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a table
     * @return an insert edit adding a new empty row, or empty when outside a table
     */
    public static Optional<TextEdit> insertRowAfter(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        Optional<SyntaxNode> maybeTable = tableAt(tree, offset);
        if (maybeTable.isEmpty()) {
            return Optional.empty();
        }
        List<SyntaxNode> rows = maybeTable.get().nodes(NodeKind.ROW);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        SyntaxNode targetRow = findRowAt(rows, offset);
        int columnCount = Math.max(1, pipeCount(targetRow) - 1);
        String text = tree.text();
        String eol = GherkinFormatter.Options.preservingLineSeparator(text).lineSeparator();
        int lineStart = tree.lineStart(tree.line(targetRow.offset()));
        String margin = horizontalMargin(text, lineStart, targetRow.offset());
        int insertAt = lineEndWithoutNewline(text, targetRow);

        StringBuilder newRow = new StringBuilder();
        newRow.append(eol).append(margin).append('|');
        for (int c = 0; c < columnCount; c++) {
            newRow.append("  |");
        }
        return Optional.of(TextEdit.insert(insertAt, newRow.toString()));
    }

    /**
     * Returns an edit inserting a new column named {@code header} after the column containing {@code offset} (or at the
     * end of each row if the offset is outside a specific column), formatting the updated table.
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a table
     * @param header header name for the new column
     * @return an edit replacing the table with the added column, or empty when outside a closed-row table
     */
    public static Optional<TextEdit> insertColumnAfter(SyntaxTree tree, int offset, String header) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(header, "header");
        String cleaned = header.strip();
        if (cleaned.isEmpty() || cleaned.indexOf('\n') >= 0 || cleaned.indexOf('\r') >= 0
                || cleaned.indexOf('|') >= 0 || endsWithOddBackslashes(cleaned)) {
            throw new IllegalArgumentException("Invalid column header: " + header);
        }
        Optional<SyntaxNode> maybeTable = tableAt(tree, offset);
        if (maybeTable.isEmpty()) {
            return Optional.empty();
        }
        SyntaxNode table = maybeTable.get();
        List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        String text = tree.text();
        List<List<String>> escapedRows = new ArrayList<>(rows.size());
        for (SyntaxNode row : rows) {
            List<String> cells = closedRawCells(text, row);
            if (cells == null) {
                return Optional.empty();
            }
            escapedRows.add(new ArrayList<>(cells));
        }

        int insertCol = columnIndexForInsert(rows, offset);
        for (int r = 0; r < escapedRows.size(); r++) {
            List<String> rowCells = escapedRows.get(r);
            int targetIdx = Math.min(insertCol, rowCells.size());
            rowCells.add(targetIdx, r == 0 ? cleaned : "");
        }

        String eol = GherkinFormatter.Options.preservingLineSeparator(text).lineSeparator();
        SyntaxNode firstRow = rows.get(0);
        SyntaxNode lastRow = rows.get(rows.size() - 1);
        int replaceStart = tree.lineStart(tree.line(firstRow.offset()));
        String margin = horizontalMargin(text, replaceStart, firstRow.offset());
        int replaceEnd = lineEndWithoutNewline(text, lastRow);
        String formatted = formatTablePreservingComments(table, rows, escapedRows, margin, eol);
        return Optional.of(TextEdit.replace(replaceStart, replaceEnd, formatted));
    }

    private static boolean endsWithOddBackslashes(String text) {
        int count = 0;
        for (int i = text.length() - 1; i >= 0 && text.charAt(i) == '\\'; i--) {
            count++;
        }
        return (count & 1) == 1;
    }

    private static String formatTablePreservingComments(SyntaxNode table, List<SyntaxNode> rows,
                                                        List<List<String>> escapedRows, String margin, String eol) {
        String formatted = GherkinFormatter.formatTable(escapedRows, margin, eol);
        if (formatted.endsWith(eol)) {
            formatted = formatted.substring(0, formatted.length() - eol.length());
        }
        List<SyntaxToken> comments = new ArrayList<>();
        int firstRowStart = rows.get(0).offset();
        int lastRowEnd = rows.get(rows.size() - 1).end();
        for (SyntaxElement child : table.children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.COMMENT
                    && token.offset() > firstRowStart && token.offset() < lastRowEnd) {
                comments.add(token);
            }
        }
        if (comments.isEmpty()) {
            return formatted;
        }
        String[] formattedRows = formatted.split(eol, -1);
        StringBuilder out = new StringBuilder(formatted.length() + comments.size() * 32);
        int commentIdx = 0;
        for (int r = 0; r < rows.size(); r++) {
            int rowStart = rows.get(r).offset();
            while (commentIdx < comments.size() && comments.get(commentIdx).offset() < rowStart) {
                if (!out.isEmpty()) {
                    out.append(eol);
                }
                out.append(margin).append(comments.get(commentIdx).text().stripTrailing());
                commentIdx++;
            }
            if (!out.isEmpty()) {
                out.append(eol);
            }
            out.append(formattedRows[r]);
        }
        return out.toString();
    }

    /**
     * Converts a plain {@link NodeKind#SCENARIO} containing {@code offset} into a Scenario Outline with an
     * {@code Examples} table seeded from any existing {@code <placeholder>} parameters (or a single {@code value}
     * column).
     *
     * @param tree   a syntax tree
     * @param offset 0-based UTF-16 offset inside a scenario
     * @return a replacement edit, or empty when no regular scenario is at {@code offset}
     */
    public static Optional<TextEdit> convertToOutline(SyntaxTree tree, int offset) {
        Objects.requireNonNull(tree, "tree");
        if (offset < 0 || offset > tree.text().length()) {
            return Optional.empty();
        }
        SyntaxNode scenario = null;
        SyntaxNode feature = null;
        for (int at : candidateOffsets(offset)) {
            List<SyntaxNode> path = tree.nodesAt(at);
            for (int i = path.size() - 1; i >= 0; i--) {
                SyntaxNode node = path.get(i);
                if (scenario == null && node.kind() == NodeKind.SCENARIO) {
                    scenario = node;
                } else if (feature == null && node.kind() == NodeKind.FEATURE) {
                    feature = node;
                }
            }
            if (scenario != null) {
                break;
            }
        }
        if (scenario == null || ScenarioOutlines.isOutline(scenario)) {
            return Optional.empty();
        }
        SyntaxToken keywordToken = scenario.token(TokenKind.SCENARIO_KEYWORD);
        if (keywordToken == null) {
            return Optional.empty();
        }
        GherkinDialect dialect = feature != null ? tree.dialect(feature) : GherkinDialect.ENGLISH;
        String outlineKeyword = dialect.scenarioOutlineKeywords().isEmpty()
                ? "Scenario Outline"
                : dialect.scenarioOutlineKeywords().get(0);
        String examplesKeyword = dialect.examplesKeywords().isEmpty()
                ? "Examples"
                : dialect.examplesKeywords().get(0);

        String text = tree.text();
        String eol = GherkinFormatter.Options.preservingLineSeparator(text).lineSeparator();
        int scenarioLineStart = tree.lineStart(tree.line(keywordToken.offset()));
        String scenarioMargin = horizontalMargin(text, scenarioLineStart, keywordToken.offset());
        String examplesMargin = scenarioMargin + "  ";
        String tableMargin = examplesMargin + "  ";

        Set<String> columnNames = new LinkedHashSet<>();
        for (OutlineParameter parameter : ScenarioOutlines.parameters(tree, scenario)) {
            columnNames.add(parameter.name());
        }
        if (columnNames.isEmpty()) {
            columnNames.add("value");
        }

        int bodyEnd = trimmedNodeEnd(text, scenario);
        StringBuilder replacement = new StringBuilder();
        replacement.append(outlineKeyword);
        replacement.append(text, keywordToken.end(), bodyEnd);
        replacement.append(eol).append(eol).append(examplesMargin).append(examplesKeyword).append(':').append(eol);
        replacement.append(tableMargin).append('|');
        for (String column : columnNames) {
            replacement.append(' ').append(column).append(" |");
        }
        replacement.append(eol);
        replacement.append(tableMargin).append('|');
        for (String column : columnNames) {
            replacement.append(' ').append(" ".repeat(column.codePointCount(0, column.length()))).append(" |");
        }
        return Optional.of(TextEdit.replace(keywordToken.offset(), bodyEnd, replacement.toString()));
    }

    private static int[] candidateOffsets(int offset) {
        return offset > 0 ? new int[]{offset, offset - 1} : new int[]{offset};
    }

    private static String horizontalMargin(String text, int lineStart, int limit) {
        int end = lineStart;
        while (end < limit && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        return text.substring(lineStart, end);
    }

    private static int lineEndWithoutNewline(String text, SyntaxNode row) {
        int end = row.end();
        while (end > row.offset()) {
            char c = text.charAt(end - 1);
            if (c == '\n' || c == '\r') {
                end--;
            } else {
                break;
            }
        }
        return end;
    }

    private static int trimmedNodeEnd(String text, SyntaxNode node) {
        int end = node.end();
        while (end > node.offset()) {
            char c = text.charAt(end - 1);
            if (c == '\n' || c == '\r' || c == ' ' || c == '\t') {
                end--;
            } else {
                break;
            }
        }
        return end;
    }

    private static @Nullable List<String> closedRawCells(String text, SyntaxNode row) {
        List<SyntaxToken> pipes = pipesOf(row);
        SyntaxToken lastSignificant = null;
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && !token.kind().isTrivia()) {
                lastSignificant = token;
            }
        }
        if (pipes.size() < 2 || lastSignificant == null || lastSignificant.kind() != TokenKind.PIPE) {
            return null;
        }
        List<String> cells = new ArrayList<>(pipes.size() - 1);
        for (int i = 0; i + 1 < pipes.size(); i++) {
            cells.add(text.substring(pipes.get(i).end(), pipes.get(i + 1).offset()).strip());
        }
        return cells;
    }

    private static List<CellPosition> allCellPositions(SyntaxTree tree, SyntaxNode table) {
        String text = tree.text();
        List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
        List<CellPosition> positions = new ArrayList<>();
        for (int r = 0; r < rows.size(); r++) {
            SyntaxNode row = rows.get(r);
            List<SyntaxToken> pipes = pipesOf(row);
            for (int c = 0; c + 1 < pipes.size(); c++) {
                SyntaxToken left = pipes.get(c);
                SyntaxToken right = pipes.get(c + 1);
                SyntaxToken cell = cellBetween(row, left.end(), right.offset());
                if (cell != null) {
                    positions.add(new CellPosition(r, c, cell.offset(), cell.end()));
                } else {
                    int cursor = left.end();
                    if (cursor < right.offset() && text.charAt(cursor) == ' ') {
                        cursor++;
                    }
                    positions.add(new CellPosition(r, c, cursor, cursor));
                }
            }
        }
        return positions;
    }

    private static int columnIndexForInsert(List<SyntaxNode> rows, int offset) {
        SyntaxNode row = findRowAt(rows, offset);
        List<SyntaxToken> pipes = pipesOf(row);
        if (pipes.size() < 2) {
            return 0;
        }
        for (int c = 0; c + 1 < pipes.size(); c++) {
            if (offset >= pipes.get(c).offset() && offset <= pipes.get(c + 1).offset()) {
                return c + 1;
            }
        }
        return pipes.size() - 1;
    }

    private static SyntaxNode findRowAt(List<SyntaxNode> rows, int offset) {
        for (SyntaxNode row : rows) {
            if (offset >= row.offset() && offset <= row.end()) {
                return row;
            }
        }
        return rows.get(rows.size() - 1);
    }

    private static List<SyntaxToken> pipesOf(SyntaxNode row) {
        List<SyntaxToken> pipes = new ArrayList<>();
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.PIPE) {
                pipes.add(token);
            }
        }
        return pipes;
    }

    private static int pipeCount(SyntaxNode row) {
        int count = 0;
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.PIPE) {
                count++;
            }
        }
        return count;
    }

    private static @Nullable SyntaxToken cellBetween(SyntaxNode row, int from, int to) {
        for (SyntaxElement child : row.rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.CELL
                    && token.offset() >= from && token.end() <= to) {
                return token;
            }
        }
        return null;
    }
}
